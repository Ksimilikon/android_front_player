import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import java.util.Properties
import javax.inject.Inject

/**
 * builds the player core and Android JNI bridge with cargo-ndk into
 * `libdream_player.so` for every ABI and adds it to the
 * module's jniLibs. Settings (gradle.properties / local.properties):
 * - `dream.core.dir` — the core repository (default `../rs_dream_player`);
 * - `dream.abis` — comma-separated ABIs;
 * - `dream.ndk.dir` — NDK (falls back to `ANDROID_NDK_HOME`);
 * - `dream.cargo` — cargo binary (default `cargo`; cargo-ndk is found in ~/.cargo/bin).
 *
 * Also checks that the Kotlin JNI contract in this module matches
 * `bindings/android` of the core (`syncCoreBindings` copies it over).
 */
class RustCorePlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        val local = Properties().apply {
            val text = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties"))
                .asText.orNull
            if (text != null) load(text.reader())
        }
        fun prop(name: String): String? =
            local.getProperty(name) ?: providers.gradleProperty(name).orNull

        val coreDir = rootProject.layout.projectDirectory.dir(prop("dream.core.dir") ?: "../rs_dream_player")
        val bindingsSrc = coreDir.dir("bindings/android/dev/dreamplayer/core")
        val bindingsDst = layout.projectDirectory.dir("src/main/kotlin/dev/dreamplayer/core")

        tasks.register<Sync>("syncCoreBindings") {
            group = "dream"
            description = "copies the Kotlin JNI contract from the core repository"
            from(bindingsSrc)
            into(bindingsDst)
            preserve { include("SyncDetails.kt") }
        }
        val verify = tasks.register<VerifyBindingsTask>("verifyCoreBindings") {
            group = "dream"
            expected.from(bindingsSrc.asFileTree)
            actual.from(bindingsDst.asFileTree)
        }

        val cargoNdk = tasks.register<CargoNdkTask>("cargoNdkBuild") {
            group = "dream"
            description = "builds libdream_player.so with cargo-ndk"
            dependsOn(verify)
            modsEnabled.set(target.withMods)
            this.coreDir.set(coreDir)
            nativeDir.set(rootProject.layout.projectDirectory.dir("native"))
            modDir.set(rootProject.layout.projectDirectory.dir(prop("dream.mod.ytdlp.dir") ?: "../rs_mod_ytdlp"))
            abis.set((prop("dream.abis") ?: "arm64-v8a,x86_64").split(',').map(String::trim).filter(String::isNotEmpty))
            cargo.set(prop("dream.cargo") ?: "cargo")
            ndkDir.set(prop("dream.ndk.dir") ?: System.getenv("ANDROID_NDK_HOME") ?: "")
            platform.set(Sdk.MIN)
            outputDir.set(layout.buildDirectory.dir("rustJniLibs"))
        }

        extensions.getByType<LibraryAndroidComponentsExtension>().onVariants { variant ->
            variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoNdk, CargoNdkTask::outputDir)
        }
    }
}

abstract class CargoNdkTask : DefaultTask() {
    @get:Internal
    abstract val coreDir: DirectoryProperty

    @get:Input abstract val modsEnabled: Property<Boolean>
    @get:Internal abstract val nativeDir: DirectoryProperty
    @get:Internal abstract val modDir: DirectoryProperty

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Input
    abstract val cargo: Property<String>

    @get:Input
    abstract val ndkDir: Property<String>

    @get:Input
    abstract val platform: Property<Int>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val exec: ExecOperations

    init {
        // cargo has its own incremental build: always ask it.
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun build() {
        val ndk = ndkDir.get()
        if (ndk.isEmpty()) {
            throw GradleException("NDK not found: set dream.ndk.dir in local.properties or ANDROID_NDK_HOME")
        }
        val withMods = modsEnabled.get()
        val work = prepareCrate(withMods)
        val triples = mapOf("arm64-v8a" to "aarch64-linux-android", "x86_64" to "x86_64-linux-android",
            "armeabi-v7a" to "armv7-linux-androideabi", "x86" to "i686-linux-android")
        val targetDir = temporaryDir.resolve(if (withMods) "target" else "target-core")
        val args = buildList {
            add("ndk")
            abis.get().forEach { add("-t"); add(it) }
            add("-P"); add(platform.get().toString())
            addAll(listOf("build", "--release", "--locked", "--lib"))
            if (withMods) addAll(listOf("--bin", "ytdlp-launcher"))
        }
        exec.exec {
            workingDir = work
            environment("ANDROID_NDK_HOME", ndk)
            environment("CARGO_TARGET_DIR", targetDir)
            val cargoBin = System.getProperty("user.home") + "/.cargo/bin"
            environment("PATH", cargoBin + java.io.File.pathSeparator + System.getenv("PATH").orEmpty())
            commandLine(listOf(cargo.get()) + args)
        }
        val out = outputDir.get().asFile
        out.listFiles()?.filter { it.name !in abis.get() }?.forEach { it.deleteRecursively() }
        for (abi in abis.get()) {
            val built = targetDir.resolve(triples.getValue(abi)).resolve("release")
            val dest = out.resolve(abi).apply { mkdirs() }
            built.resolve(LIBRARY).copyTo(dest.resolve(LIBRARY), overwrite = true)
            val launcher = dest.resolve("libytdlp_launcher.so")
            if (withMods) built.resolve("ytdlp-launcher").copyTo(launcher, overwrite = true)
            else if (launcher.exists() && !launcher.delete()) throw GradleException("Cannot remove $launcher")
        }
    }

    private fun prepareCrate(withMods: Boolean): java.io.File {
        val source = nativeDir.get().asFile
        val manifest = if (withMods) source else source.resolve("plain")
        val work = temporaryDir.resolve(if (withMods) "crate" else "crate-core").apply { mkdirs() }
        val crate = if (withMods) work else work.resolve("plain")
        if (!withMods) {
            source.resolve("src/sync_details.rs").copyTo(work.resolve("src/sync_details.rs"), overwrite = true)
        }
        manifest.resolve("src").copyRecursively(crate.resolve("src"), overwrite = true)
        manifest.resolve("Cargo.lock").copyTo(crate.resolve("Cargo.lock"), overwrite = true)
        fun path(dir: java.io.File) = dir.canonicalFile.invariantSeparatorsPath.replace("\"", "\\\"")
        val corePath = if (withMods) "../../rs_dream_player" else "../../../rs_dream_player"
        crate.resolve("Cargo.toml").writeText(manifest.resolve("Cargo.toml").readText()
            .replace(corePath, path(coreDir.get().asFile))
            .replace("../../rs_mod_ytdlp", path(modDir.get().asFile)))
        return crate
    }

    private companion object {
        const val LIBRARY = "libdream_player.so"
    }
}

abstract class VerifyBindingsTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val expected: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val actual: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val want = expected.files.associateBy { it.name }
        val have = actual.files.associateBy { it.name }
        val diff = want.filter { (name, f) -> have[name]?.readText() != f.readText() }.keys
        if (diff.isNotEmpty()) {
            throw GradleException(
                "the JNI contract differs from the core bindings: $diff. Run ./gradlew :core:ffi:syncCoreBindings"
            )
        }
    }
}
