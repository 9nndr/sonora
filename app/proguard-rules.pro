-dontobfuscate
# Line numbers make crash reports point at the exact code.
-keepattributes SourceFile,LineNumberTable

## NewPipeExtractor
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}

## Rhino JavaScript runtime used by NewPipeExtractor
-keep class org.mozilla.javascript.* { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.javascript.engine.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-keep class jdk.dynalink.** { *; }
-dontwarn jdk.dynalink.**

## OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
}

## Sonora kotlinx.serialization models
-keep,includedescriptorclasses class com.anir.sonora.**$$serializer { *; }
-keepclassmembers class com.anir.sonora.** {
    *** Companion;
}
-keepclasseswithmembers class com.anir.sonora.** {
    kotlinx.serialization.KSerializer serializer(...);
}
