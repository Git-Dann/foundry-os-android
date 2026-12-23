# kotlinx.serialization: keep generated serializers for the ingest DTOs.
-keepclassmembers class uk.co.gitwork.foundry.core.sync.** { *** Companion; *** serializer(...); }
-keep,includedescriptorclasses class uk.co.gitwork.foundry.core.sync.**$$serializer { *; }

# sherpa-onnx: its native code reads these classes' fields and methods by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
