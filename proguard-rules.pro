-dontobfuscate
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*

-keep class com.marslinux.link.LinkCore { native <methods>; }

-keep @com.marslinux.link.plugins.PluginFactory$LoadablePlugin class * { <init>(); }
