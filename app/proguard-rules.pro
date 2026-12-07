# Laterbox Proguard / R8 Optimization & Obfuscation Rules

# Room SQLite Database (KSP generates compile-time DAO/Entity implementations; Room ships consumer rules)
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# WorkManager Workers
-keep class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Coil & Compose ship their own consumer ProGuard rules
-dontwarn coil.**
-dontwarn androidx.compose.**

# youtubedl-android (yt-dlp, FFmpeg, QuickJS)
-keep class com.yausername.** { *; }
-dontwarn com.yausername.**

# Apache Commons Compress (ExtraFieldUtils uses Class.newInstance() reflection on ZipExtraField subclasses;
# youtubedl-android uses zip/tar/compressor streams)
-keep class org.apache.commons.compress.archivers.zip.** { *; }
-keep class org.apache.commons.compress.archivers.tar.** { *; }
-keep class org.apache.commons.compress.compressors.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.apache.commons.io.**

# Jackson JSON Models & Databind (used by YoutubeDL.getInfo, VideoInfo, and YoutubeDLUpdater)
-keep class com.fasterxml.jackson.databind.** { *; }
-keep class com.fasterxml.jackson.annotation.** { *; }
-dontwarn com.fasterxml.jackson.**

# Media Engine Diagnostics & States (Prevents minifying diagnostic state/enum names in logs)
-keep class com.laterbox.app.media.data.adapters.ytdlp.** { *; }
-keep class com.laterbox.app.media.domain.model.** { *; }

# Transcript Extraction Diagnostics & Exceptions (Prevents R8 obfuscating exception class names)
-keep class com.laterbox.app.transcript.domain.** { *; }
-keep class com.laterbox.app.transcript.data.HttpStatusException { *; }
-keep class com.laterbox.app.transcript.data.InternalTimeoutException { *; }
-keep class com.laterbox.app.transcript.data.LaterboxYouTubeTranscriptDataSource$YtDlpExecutionException { *; }

