# Native methods and Java entry points used by ExecuTorch and its loader.
-keep class org.pytorch.executorch.** { *; }
-keep class com.facebook.jni.** { *; }
-keep class com.facebook.soloader.** { *; }

# WorkManager persists the worker's class name across app updates.
-keep class com.ranjit.semanticphotosearch.worker.GalleryIndexWorker { *; }

# Keep the Room schema types, DAOs, and generated implementations together.
-keep class com.ranjit.semanticphotosearch.data.db.AppDatabase { *; }
-keep class com.ranjit.semanticphotosearch.data.db.AppDatabase_Impl { *; }
-keep interface com.ranjit.semanticphotosearch.data.db.PhotoEmbeddingDao { *; }
-keep class com.ranjit.semanticphotosearch.data.db.PhotoEmbeddingDao_Impl { *; }
-keep class com.ranjit.semanticphotosearch.data.db.PhotoEmbeddingEntity { *; }
-keep class com.ranjit.semanticphotosearch.data.db.MediaMetadataRow { *; }
