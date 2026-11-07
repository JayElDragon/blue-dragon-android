/**
 * @file        core/filesystem_android.cpp
 * @brief       Android Storage Access Framework (content:// URI) support.
 *
 * Scoped storage means the game's files often can't be reached by a plain
 * path -- the user picks them through Android's document picker, which
 * hands back a content:// URI instead of a filesystem path. Opening one
 * requires going through the JVM's ContentResolver; there's no POSIX path
 * that reaches it.
 *
 * @copyright   Copyright (c) 2026 Tom Clay <tomc@tctechstuff.com>
 * @license     BSD 3-Clause License
 */

#include <rex/filesystem.h>

#include <jni.h>

#include <SDL3/SDL_system.h>

namespace rex {
namespace filesystem {

bool IsAndroidContentUri(const std::string_view source) {
  return source.starts_with("content://");
}

int OpenAndroidContentFileDescriptor(const std::string_view uri, const char* mode) {
  auto* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
  auto activity = static_cast<jobject>(SDL_GetAndroidActivity());
  if (!env || !activity) {
    return -1;
  }

  int file_descriptor = -1;

  jstring j_uri_string = env->NewStringUTF(std::string(uri).data());
  jstring j_mode = env->NewStringUTF(mode);

  jclass uri_class = env->FindClass("android/net/Uri");
  jmethodID parse_method =
      env->GetStaticMethodID(uri_class, "parse", "(Ljava/lang/String;)Landroid/net/Uri;");
  jobject j_uri = env->CallStaticObjectMethod(uri_class, parse_method, j_uri_string);

  jclass activity_class = env->GetObjectClass(activity);
  jmethodID get_content_resolver_method = env->GetMethodID(
      activity_class, "getContentResolver", "()Landroid/content/ContentResolver;");
  jobject content_resolver = env->CallObjectMethod(activity, get_content_resolver_method);

  jclass content_resolver_class = env->GetObjectClass(content_resolver);
  jmethodID open_fd_method =
      env->GetMethodID(content_resolver_class, "openFileDescriptor",
                        "(Landroid/net/Uri;Ljava/lang/String;)Landroid/os/ParcelFileDescriptor;");
  jobject parcel_fd = env->CallObjectMethod(content_resolver, open_fd_method, j_uri, j_mode);

  // openFileDescriptor throws FileNotFoundException on a bad/revoked URI --
  // clear it so it doesn't leak into whatever JNI call happens next.
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
    parcel_fd = nullptr;
  }

  if (parcel_fd) {
    jclass parcel_fd_class = env->GetObjectClass(parcel_fd);
    jmethodID detach_fd_method = env->GetMethodID(parcel_fd_class, "detachFd", "()I");
    // detachFd() hands us ownership of the raw fd (the ParcelFileDescriptor
    // will no longer close it), matching what PosixMappedMemory expects to
    // own and close() itself.
    file_descriptor = env->CallIntMethod(parcel_fd, detach_fd_method);
    env->DeleteLocalRef(parcel_fd_class);
    env->DeleteLocalRef(parcel_fd);
  }

  env->DeleteLocalRef(content_resolver_class);
  env->DeleteLocalRef(content_resolver);
  env->DeleteLocalRef(activity_class);
  env->DeleteLocalRef(j_uri);
  env->DeleteLocalRef(uri_class);
  env->DeleteLocalRef(j_mode);
  env->DeleteLocalRef(j_uri_string);
  // SDL_GetAndroidActivity() hands back a local ref the caller owns.
  env->DeleteLocalRef(activity);

  return file_descriptor;
}

int CreateAndroidDocumentsFile(const std::string_view display_name,
                                const std::string_view mime_type) {
  auto* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
  auto activity = static_cast<jobject>(SDL_GetAndroidActivity());
  if (!env || !activity) {
    return -1;
  }

  int file_descriptor = -1;

  // ContentValues values = new ContentValues();
  jclass values_class = env->FindClass("android/content/ContentValues");
  jmethodID values_ctor = env->GetMethodID(values_class, "<init>", "()V");
  jobject values = env->NewObject(values_class, values_ctor);
  jmethodID put_string_method = env->GetMethodID(
      values_class, "put", "(Ljava/lang/String;Ljava/lang/String;)V");

  // values.put(MediaColumns.DISPLAY_NAME, display_name);
  jstring j_display_name_key = env->NewStringUTF("_display_name");
  jstring j_display_name = env->NewStringUTF(std::string(display_name).data());
  env->CallVoidMethod(values, put_string_method, j_display_name_key, j_display_name);

  // values.put(MediaColumns.MIME_TYPE, mime_type);
  jstring j_mime_type_key = env->NewStringUTF("mime_type");
  jstring j_mime_type = env->NewStringUTF(std::string(mime_type).data());
  env->CallVoidMethod(values, put_string_method, j_mime_type_key, j_mime_type);

  // values.put(MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS);
  // "Documents" is Environment.DIRECTORY_DOCUMENTS's actual (stable,
  // documented) string value -- hardcoding it skips a second JNI round trip
  // to read that static field for no benefit.
  jstring j_relative_path_key = env->NewStringUTF("relative_path");
  jstring j_relative_path = env->NewStringUTF("Documents");
  env->CallVoidMethod(values, put_string_method, j_relative_path_key, j_relative_path);

  // Uri collection = MediaStore.Files.getContentUri("external");
  jclass files_class = env->FindClass("android/provider/MediaStore$Files");
  jmethodID get_content_uri_method =
      env->GetStaticMethodID(files_class, "getContentUri", "(Ljava/lang/String;)Landroid/net/Uri;");
  jstring j_external = env->NewStringUTF("external");
  jobject collection_uri = env->CallStaticObjectMethod(files_class, get_content_uri_method, j_external);

  // ContentResolver resolver = activity.getContentResolver();
  jclass activity_class = env->GetObjectClass(activity);
  jmethodID get_content_resolver_method = env->GetMethodID(
      activity_class, "getContentResolver", "()Landroid/content/ContentResolver;");
  jobject content_resolver = env->CallObjectMethod(activity, get_content_resolver_method);
  jclass content_resolver_class = env->GetObjectClass(content_resolver);

  // Uri file_uri = resolver.insert(collection, values);
  jmethodID insert_method = env->GetMethodID(
      content_resolver_class, "insert",
      "(Landroid/net/Uri;Landroid/content/ContentValues;)Landroid/net/Uri;");
  jobject file_uri = env->CallObjectMethod(content_resolver, insert_method, collection_uri, values);
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
    file_uri = nullptr;
  }

  if (file_uri) {
    // ParcelFileDescriptor pfd = resolver.openFileDescriptor(file_uri, "w");
    jstring j_mode = env->NewStringUTF("w");
    jmethodID open_fd_method =
        env->GetMethodID(content_resolver_class, "openFileDescriptor",
                          "(Landroid/net/Uri;Ljava/lang/String;)Landroid/os/ParcelFileDescriptor;");
    jobject parcel_fd = env->CallObjectMethod(content_resolver, open_fd_method, file_uri, j_mode);
    if (env->ExceptionCheck()) {
      env->ExceptionClear();
      parcel_fd = nullptr;
    }
    if (parcel_fd) {
      jclass parcel_fd_class = env->GetObjectClass(parcel_fd);
      jmethodID detach_fd_method = env->GetMethodID(parcel_fd_class, "detachFd", "()I");
      file_descriptor = env->CallIntMethod(parcel_fd, detach_fd_method);
      env->DeleteLocalRef(parcel_fd_class);
      env->DeleteLocalRef(parcel_fd);
    }
    env->DeleteLocalRef(j_mode);
    env->DeleteLocalRef(file_uri);
  }

  env->DeleteLocalRef(content_resolver_class);
  env->DeleteLocalRef(content_resolver);
  env->DeleteLocalRef(activity_class);
  env->DeleteLocalRef(collection_uri);
  env->DeleteLocalRef(j_external);
  env->DeleteLocalRef(files_class);
  env->DeleteLocalRef(j_relative_path);
  env->DeleteLocalRef(j_relative_path_key);
  env->DeleteLocalRef(j_mime_type);
  env->DeleteLocalRef(j_mime_type_key);
  env->DeleteLocalRef(j_display_name);
  env->DeleteLocalRef(j_display_name_key);
  env->DeleteLocalRef(values);
  env->DeleteLocalRef(values_class);
  env->DeleteLocalRef(activity);

  return file_descriptor;
}

}  // namespace filesystem
}  // namespace rex
