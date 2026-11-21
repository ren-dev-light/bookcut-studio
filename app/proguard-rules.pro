# Keep kotlinx.serialization classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.bookcut.studio.**$$serializer { *; }
-keepclassmembers class io.github.bookcut.studio.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.bookcut.studio.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep ResolveController reflective entry points invoked by Audio/Fairlight UI panels
-keep interface io.github.bookcut.studio.core.state.ResolveController { *; }
-keepclassmembers class * implements io.github.bookcut.studio.core.state.ResolveController {
    public *;
}

