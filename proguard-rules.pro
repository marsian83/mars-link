-dontobfuscate
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*

-keep class com.marslinux.link.LinkCore { native <methods>; }

-keep @org.kde.kdeconnect.plugins.PluginFactory$LoadablePlugin class * { <init>(); }
