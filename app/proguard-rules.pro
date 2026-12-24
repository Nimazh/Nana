# Media3, Room and Compose ship their own consumer rules.
-keep class app.Nana.playback.PlaybackService

# Keep R8 shrinking and optimization, but not renaming: the app is open source, and readable names let the
# Baseline Profile's app wildcard rules match every app class after R8.
-dontobfuscate


# Credential Manager (official R8 rules): keep the Play services provider it discovers at runtime.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }

# WebRTC's native code looks up these classes and methods by name; the library ships no rules of its own.
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
