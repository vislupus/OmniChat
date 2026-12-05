# OmniChat R8 rules.
# The app uses no reflection-based serialization (platform org.json only), no JNI
# and no dynamic class loading, so the default optimized rules are sufficient.
# Add narrow keep rules here only for a concrete, verified need.

# Keep line numbers for private crash diagnosis (mapping.txt is stored by the build).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
