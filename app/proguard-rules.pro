-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-dontwarn org.slf4j.**

# Paho MQTT (Eufy robot): loads network modules via ServiceLoader and log classes by name
-keep class org.eclipse.paho.client.mqttv3.** { *; }
-keepnames class org.eclipse.paho.client.mqttv3.** { *; }
-dontwarn org.eclipse.paho.client.mqttv3.**
