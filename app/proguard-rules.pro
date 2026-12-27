# R8 leaves out code that is never used, and nothing more. Renaming, merging and inlining would save
# a little more, but problem reports are only useful when they can be read.
-dontobfuscate
-dontoptimize
-keepattributes SourceFile,LineNumberTable

# The extractor looks these up by name, to understand "3 days ago" in the languages of the sites.
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
