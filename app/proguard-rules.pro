# kotlinx.serialization keeps its own generated serializers via the plugin's consumer rules.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

# Google Cast instantiates the options provider by name from manifest meta-data (play flavor only).
-keep class app.openradio.playback.NipperCastOptionsProvider { <init>(); }
