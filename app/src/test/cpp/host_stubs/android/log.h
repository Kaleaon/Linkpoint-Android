#ifndef LINKPOINT_HOST_STUB_ANDROID_LOG_H_
#define LINKPOINT_HOST_STUB_ANDROID_LOG_H_

#include <cstdarg>

enum android_LogPriority {
    ANDROID_LOG_UNKNOWN = 0,
    ANDROID_LOG_DEFAULT,
    ANDROID_LOG_VERBOSE,
    ANDROID_LOG_DEBUG,
    ANDROID_LOG_INFO,
    ANDROID_LOG_WARN,
    ANDROID_LOG_ERROR,
    ANDROID_LOG_FATAL,
    ANDROID_LOG_SILENT,
};

inline int __android_log_print(int /* prio */, const char* /* tag */, const char* /* fmt */, ...) {
    return 0;
}

#endif  // LINKPOINT_HOST_STUB_ANDROID_LOG_H_
