// Installed as an ELF executable by Android's native library extractor.
use std::{env, os::unix::process::CommandExt, path::PathBuf, process::Command};

fn main() -> std::io::Result<()> {
    let files = PathBuf::from(env::var_os("DREAM_YTDLP_HOME").ok_or(std::io::ErrorKind::NotFound)?);
    let bin = env::current_exe()?.parent().unwrap().to_owned();
    let python = files.join("packages/python/usr");
    let is_ffmpeg = env::args_os()
        .next()
        .is_some_and(|name| PathBuf::from(name).ends_with("ffmpeg"));
    let mut cmd = Command::new(bin.join(if is_ffmpeg {
        "libffmpeg.so"
    } else {
        "libpython.so"
    }));
    if !is_ffmpeg {
        cmd.arg(files.join("yt-dlp/yt-dlp"))
            .arg("--js-runtimes")
            .arg(format!("quickjs:{}", bin.join("libqjs.so").display()))
            .arg("--ffmpeg-location")
            .arg(bin.join("libffmpeg.so"));
    }
    let error = cmd
        .args(env::args_os().skip(1))
        .env(
            "LD_LIBRARY_PATH",
            format!(
                "{}:{}",
                python.join("lib").display(),
                files.join("packages/ffmpeg/usr/lib").display()
            ),
        )
        .env("PYTHONHOME", &python)
        .env("HOME", &files)
        .env("SSL_CERT_FILE", python.join("etc/tls/cert.pem"))
        .exec();
    Err(error)
}
