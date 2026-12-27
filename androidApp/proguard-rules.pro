# Nothing's SDK comes without rules and hides its errors: if R8 broke it, the lights would just stay off. So it is left whole.
-keep class com.nothing.** { *; }
-keep class com.nothinglondon.** { *; }

# Crash reports need line numbers. R8 also writes the id of the matching mapping.txt into them.
-keepattributes SourceFile,LineNumberTable

# Traces and crash reports name GlyphKit's own messages and errors, on the computer too.
-keepnames class np.com.manjultamrakar.glyphkit.**
