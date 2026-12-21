# Media3, Room and Compose ship their own consumer rules.
-keep class app.luma.playback.PlaybackService

# Keep R8 shrinking and optimization, but not renaming: the app is open source, and readable names let the
# Baseline Profile's app wildcard rules match every app class after R8.
-dontobfuscate

