# Keep OpenRUM public entry points and ContentProvider used for cold-start measurement.
-keep class dev.openrum.android.OpenRUM { *; }
-keep class dev.openrum.android.integrations.AppStartContentProvider { *; }
-keepattributes LineNumberTable,SourceFile
