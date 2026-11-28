# Commons Compress instantiates ZIP extra fields by reflection when unpacking
# the Python and FFmpeg runtimes on the first mod start.
-keep,allowobfuscation class * implements org.apache.commons.compress.archivers.zip.ZipExtraField {
    public <init>();
}
