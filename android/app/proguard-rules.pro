-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions,SourceFile,LineNumberTable

-keep class uniffi.argon_core.** { *; }

-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keep class * extends com.sun.jna.Structure { *; }
-keep class * extends com.sun.jna.PointerType { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    public <fields>;
    public <init>(...);
}
-keepclassmembers class * {
    native <methods>;
}

-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}

-keep class org.json.** { *; }
-dontwarn org.json.**

-keep class com.k2fsa.sherpa.onnx.** { *; }

-keep class ai.onnxruntime.** { *; }

-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn java.beans.**

-keepclassmembers class uz.tingeai.argon.ui.web.** {
    @android.webkit.JavascriptInterface <methods>;
}
