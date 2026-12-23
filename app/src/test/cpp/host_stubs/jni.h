#ifndef LINKPOINT_HOST_STUB_JNI_H_
#define LINKPOINT_HOST_STUB_JNI_H_

#include <cstdint>

#define JNIEXPORT
#define JNICALL

typedef uint8_t jboolean;
typedef int32_t jint;
typedef int64_t jlong;
typedef void* jobject;
struct JNIEnv;

#define JNI_FALSE 0
#define JNI_TRUE 1

#endif  // LINKPOINT_HOST_STUB_JNI_H_
