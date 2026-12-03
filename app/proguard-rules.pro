# Hadaf – R8 nur zum Optimieren, keine Umbenennung (Fehlerberichte und Reflexion bleiben lesbar/stabil)
-dontobfuscate

# Eigener Code bleibt vollständig erhalten (Widgets, Dienste, Empfänger, Reflexion)
-keep class com.gebetszeiten.app.** { *; }

# MapLibre bringt eigene Regeln mit; zur Sicherheit die nativen Brücken behalten
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**

# Optionale Abhängigkeiten von OkHttp (von MapLibre benutzt)
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn okhttp3.internal.platform.**
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**
