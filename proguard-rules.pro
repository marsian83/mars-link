-dontobfuscate
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*

-keep class dev.marsian.link.LinkCore { native <methods>; }

-keep @org.kde.kdeconnect.plugins.PluginFactory$LoadablePlugin class * { <init>(); }
