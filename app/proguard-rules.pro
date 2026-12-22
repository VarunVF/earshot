# Media3, Room and DataStore ship their own consumer rules. Add app-specific rules here.

# The tag editor's library makes ID3 frames by class name, and mentions desktop Java classes it never reaches here.
# It writes to people's music files, so it's kept exactly as it was tested.
-keep class org.jaudiotagger.** { *; }
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.swing.**
