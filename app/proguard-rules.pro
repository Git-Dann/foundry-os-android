# kotlinx.serialization: keep generated serializers for the ingest DTOs.
-keepclassmembers class uk.co.gitwork.foundry.core.sync.** { *** Companion; *** serializer(...); }
-keep,includedescriptorclasses class uk.co.gitwork.foundry.core.sync.**$$serializer { *; }
