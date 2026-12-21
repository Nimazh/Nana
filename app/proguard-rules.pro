# Media3, Room and Compose ship their own consumer rules.
-keep class app.luma.playback.PlaybackService

# Keep R8 shrinking and optimization, but not renaming: the app is open source, and readable names let the
# Baseline Profile's app wildcard rules match every app class after R8.
-dontobfuscate


# Credential Manager (official R8 rules): keep the Play services provider it discovers at runtime.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }
