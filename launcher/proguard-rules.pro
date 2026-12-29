# The reader builds parts of itself from their names, and its pages call it from JavaScript.
-keep class org.readium.** { *; }

# The engine of the search calls it from native code.
-keep class ai.onnxruntime.** { *; }
