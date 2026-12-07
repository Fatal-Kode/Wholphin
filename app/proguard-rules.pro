-keepattributes SourceFile,LineNumberTable


-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
  <fields>;
  <methods>;
}
-dontwarn com.google.protobuf.**

# TODO investigate using smaller scope
-keep class com.google.common.cache.** { *; }

# Media3SubtitleOverride uses reflection to access/modify these fields
-keep class androidx.media3.ui.SubtitleView {
  private androidx.media3.ui.SubtitleView$Output output;
}
-keep class androidx.media3.ui.CanvasSubtitleOutput {
  private final java.util.List painters;
}
-keep class androidx.media3.ui.SubtitlePainter {
  private final float outlineWidth;
}

# Keep external/native functions
-keep class com.suyashbelekar.exoplayerhdrutils.libdovi.LibDovi { *; }

# Keep readable stack traces for the fMP4 HLS seek crash while diagnosing TrueHD.
-keep,allowshrinking class androidx.media3.extractor.mp4.FragmentedMp4Extractor** { *; }
-keep,allowshrinking class androidx.media3.exoplayer.hls.HlsMediaChunk { *; }
-keep,allowshrinking class androidx.media3.exoplayer.hls.BundledHlsMediaChunkExtractor { *; }
-keep,allowshrinking class com.github.damontecres.wholphin.util.TrueHdChunkExtractor { *; }
