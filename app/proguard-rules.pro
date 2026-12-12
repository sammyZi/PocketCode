# kotlinx.serialization keeps its generated serializers via its own consumer rules.
-dontwarn org.slf4j.**

# Google code scanner 16.1.0 ships no consumer rules; under AGP 9's R8 full mode its reflectively built
# internals get stripped and GmsBarcodeScanning.getClient() NPEs in release (googlesamples/mlkit#1018).
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_code_scanner.** { *; }
