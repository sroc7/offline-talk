# Keep Kotlinx Serialization generated classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.techierocky.offlinetalk.data.model.**$$serializer { *; }
-keepclassmembers class com.techierocky.offlinetalk.data.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.techierocky.offlinetalk.data.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Concentus Opus codec classes intact
-keep class io.github.jaredmdobson.concentus.** { *; }

# Keep AndroidViewModel subclasses and constructors for ViewModelProvider reflection
-keep class com.techierocky.offlinetalk.viewmodel.** { *; }
-keep class com.techierocky.offlinetalk.OfflineTalkApp { *; }
-keep class com.techierocky.offlinetalk.data.model.** { *; }

# Keep DataStore protobuf internals intact
-keep class androidx.datastore.** { *; }

# Keep Coroutines internal debug metadata safe
-dontwarn java.lang.instrument.ClassFileTransformer
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
