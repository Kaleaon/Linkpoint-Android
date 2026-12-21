#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <jni.h>

#include <atomic>
#include <cstdint>
#include <limits>

namespace {

constexpr GLenum kGlTimeElapsedExt = 0x88BF;
constexpr GLenum kGlQueryResultExt = 0x8866;
constexpr GLenum kGlQueryResultAvailableExt = 0x8867;
constexpr GLenum kGlGpuDisjointExt = 0x8FBB;

using GlGenQueriesExtFn = void(GL_APIENTRY*)(GLsizei, GLuint*);
using GlDeleteQueriesExtFn = void(GL_APIENTRY*)(GLsizei, const GLuint*);
using GlBeginQueryExtFn = void(GL_APIENTRY*)(GLenum, GLuint);
using GlEndQueryExtFn = void(GL_APIENTRY*)(GLenum);
using GlGetQueryObjectuivExtFn = void(GL_APIENTRY*)(GLuint, GLenum, GLuint*);
using GlGetQueryObjectui64vExtFn = void(GL_APIENTRY*)(GLuint, GLenum, uint64_t*);

std::atomic<GlGenQueriesExtFn> g_gen_queries_ext{nullptr};
std::atomic<GlDeleteQueriesExtFn> g_delete_queries_ext{nullptr};
std::atomic<GlBeginQueryExtFn> g_begin_query_ext{nullptr};
std::atomic<GlEndQueryExtFn> g_end_query_ext{nullptr};
std::atomic<GlGetQueryObjectuivExtFn> g_get_query_object_uiv_ext{nullptr};
std::atomic<GlGetQueryObjectui64vExtFn> g_get_query_object_ui64v_ext{nullptr};

template <typename Fn>
Fn resolve_egl_proc(const char* name) {
    return reinterpret_cast<Fn>(eglGetProcAddress(name));
}

bool ensure_entry_points_resolved() {
    auto gen_fn = g_gen_queries_ext.load(std::memory_order_acquire);
    auto del_fn = g_delete_queries_ext.load(std::memory_order_acquire);
    auto begin_fn = g_begin_query_ext.load(std::memory_order_acquire);
    auto end_fn = g_end_query_ext.load(std::memory_order_acquire);
    auto uiv_fn = g_get_query_object_uiv_ext.load(std::memory_order_acquire);
    auto ui64v_fn = g_get_query_object_ui64v_ext.load(std::memory_order_acquire);

    if (gen_fn != nullptr && del_fn != nullptr && begin_fn != nullptr &&
        end_fn != nullptr && uiv_fn != nullptr && ui64v_fn != nullptr) {
        return true;
    }

    gen_fn = resolve_egl_proc<GlGenQueriesExtFn>("glGenQueriesEXT");
    del_fn = resolve_egl_proc<GlDeleteQueriesExtFn>("glDeleteQueriesEXT");
    begin_fn = resolve_egl_proc<GlBeginQueryExtFn>("glBeginQueryEXT");
    end_fn = resolve_egl_proc<GlEndQueryExtFn>("glEndQueryEXT");
    uiv_fn = resolve_egl_proc<GlGetQueryObjectuivExtFn>("glGetQueryObjectuivEXT");
    ui64v_fn = resolve_egl_proc<GlGetQueryObjectui64vExtFn>("glGetQueryObjectui64vEXT");

    if (gen_fn == nullptr || del_fn == nullptr || begin_fn == nullptr ||
        end_fn == nullptr || uiv_fn == nullptr || ui64v_fn == nullptr) {
        return false;
    }

    g_gen_queries_ext.store(gen_fn, std::memory_order_release);
    g_delete_queries_ext.store(del_fn, std::memory_order_release);
    g_begin_query_ext.store(begin_fn, std::memory_order_release);
    g_end_query_ext.store(end_fn, std::memory_order_release);
    g_get_query_object_uiv_ext.store(uiv_fn, std::memory_order_release);
    g_get_query_object_ui64v_ext.store(ui64v_fn, std::memory_order_release);
    return true;
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_app_linkpoint_viewer_world_gles_NativeGlesGpuTimer_nativeResolveEntryPoints(
    JNIEnv* /* env */,
    jobject /* thiz */) {
    return ensure_entry_points_resolved() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_app_linkpoint_viewer_world_gles_NativeGlesGpuTimer_nativeGenQuery(
    JNIEnv* /* env */,
    jobject /* thiz */) {
    auto gen_fn = g_gen_queries_ext.load(std::memory_order_acquire);
    if (gen_fn == nullptr) {
        return 0;
    }
    GLuint id = 0;
    gen_fn(1, &id);
    return static_cast<jint>(id);
}

JNIEXPORT void JNICALL
Java_app_linkpoint_viewer_world_gles_NativeGlesGpuTimer_nativeDeleteQuery(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint query_id) {
    if (query_id <= 0) {
        return;
    }
    auto del_fn = g_delete_queries_ext.load(std::memory_order_acquire);
    if (del_fn == nullptr) {
        return;
    }
    const GLuint id = static_cast<GLuint>(query_id);
    del_fn(1, &id);
}

JNIEXPORT jboolean JNICALL
Java_app_linkpoint_viewer_world_gles_NativeGlesGpuTimer_nativeBeginTimeElapsedQuery(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint query_id) {
    if (query_id <= 0) {
        return JNI_FALSE;
    }
    auto begin_fn = g_begin_query_ext.load(std::memory_order_acquire);
    if (begin_fn == nullptr) {
        return JNI_FALSE;
    }
    begin_fn(kGlTimeElapsedExt, static_cast<GLuint>(query_id));
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_app_linkpoint_viewer_world_gles_NativeGlesGpuTimer_nativeEndTimeElapsedQuery(
    JNIEnv* /* env */,
    jobject /* thiz */) {
    auto end_fn = g_end_query_ext.load(std::memory_order_acquire);
    if (end_fn == nullptr) {
        return;
    }
    end_fn(kGlTimeElapsedExt);
}

JNIEXPORT jlong JNICALL
Java_app_linkpoint_viewer_world_gles_NativeGlesGpuTimer_nativePollQueryResultNanos(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint query_id) {
    if (query_id <= 0) {
        return -1;
    }
    auto uiv_fn = g_get_query_object_uiv_ext.load(std::memory_order_acquire);
    auto ui64v_fn = g_get_query_object_ui64v_ext.load(std::memory_order_acquire);
    if (uiv_fn == nullptr || ui64v_fn == nullptr) {
        return -1;
    }
    const GLuint id = static_cast<GLuint>(query_id);
    GLuint available = 0;
    uiv_fn(id, kGlQueryResultAvailableExt, &available);
    if (available == 0) {
        return -1;
    }
    uint64_t elapsed_ns = 0;
    ui64v_fn(id, kGlQueryResultExt, &elapsed_ns);
    constexpr uint64_t kMaxJlong = static_cast<uint64_t>(std::numeric_limits<jlong>::max());
    return static_cast<jlong>(elapsed_ns > kMaxJlong ? kMaxJlong : elapsed_ns);
}

JNIEXPORT jboolean JNICALL
Java_app_linkpoint_viewer_world_gles_NativeGlesGpuTimer_nativeCheckAndClearDisjoint(
    JNIEnv* /* env */,
    jobject /* thiz */) {
    GLint disjoint = 0;
    glGetIntegerv(kGlGpuDisjointExt, &disjoint);
    return disjoint != 0 ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"
