#include "linkpoint_native_benchmark_json.h"

#include <jni.h>

#include <chrono>
#include <cstdint>
#include <cstdlib>
#include <filesystem>
#include <iostream>
#include <vector>

namespace {

constexpr const char* kSuiteName = "NativeVoiceApmBenchmark";

struct MockApmHandle {
    uint64_t applied_count = 0;
    int32_t last_sample_rate = 0;
};

MockApmHandle g_mock_apm{};

}  // namespace

extern "C" {

// Exported host mock symbols resolved via dlsym(RTLD_DEFAULT, ...) inside linkpoint_voice_apm.cpp.
__attribute__((visibility("default"))) void* linkpoint_webrtc_create_apm() {
    return &g_mock_apm;
}

__attribute__((visibility("default"))) int linkpoint_webrtc_apply_apm_config(void* apm_ptr, const void* cfg_ptr) {
    if (apm_ptr == nullptr || cfg_ptr == nullptr) {
        return -1;
    }
    auto* handle = static_cast<MockApmHandle*>(apm_ptr);
    handle->applied_count++;
    handle->last_sample_rate = 48000;
    return 0;
}

JNIEXPORT jboolean JNICALL
Java_app_linkpoint_viewer_voice_NativeVoiceApmBridge_nativeIsAvailable(JNIEnv* env, jobject thiz);

JNIEXPORT jlong JNICALL
Java_app_linkpoint_viewer_voice_NativeVoiceApmBridge_nativeCreateAndConfigure(
    JNIEnv* env,
    jobject thiz,
    jboolean echo_canceller_enabled,
    jboolean echo_canceller_mobile_mode,
    jboolean gain_controller1_enabled,
    jboolean gain_controller2_enabled,
    jboolean gain_controller2_adaptive_digital,
    jboolean high_pass_filter_enabled,
    jboolean transient_suppression_enabled,
    jboolean noise_suppression_enabled,
    jint noise_suppression_level,
    jboolean pipeline_multi_channel_render,
    jboolean pipeline_multi_channel_capture,
    jint sample_rate_hz,
    jint channels);

JNIEXPORT jboolean JNICALL
Java_app_linkpoint_viewer_voice_NativeVoiceApmBridge_nativeApplyConfig(
    JNIEnv* env,
    jobject thiz,
    jlong apm_ptr,
    jboolean echo_canceller_enabled,
    jboolean echo_canceller_mobile_mode,
    jboolean gain_controller1_enabled,
    jboolean gain_controller2_enabled,
    jboolean gain_controller2_adaptive_digital,
    jboolean high_pass_filter_enabled,
    jboolean transient_suppression_enabled,
    jboolean noise_suppression_enabled,
    jint noise_suppression_level,
    jboolean pipeline_multi_channel_render,
    jboolean pipeline_multi_channel_capture,
    jint sample_rate_hz,
    jint channels);

}  // extern "C"

int main(int argc, char** argv) {
    if (argc < 2) {
        std::cerr << "Usage: " << argv[0] << " <report_json_path>\n";
        return 2;
    }
    const std::filesystem::path report_path(argv[1]);

    if (Java_app_linkpoint_viewer_voice_NativeVoiceApmBridge_nativeIsAvailable(nullptr, nullptr) != JNI_TRUE) {
        std::cerr << "FAIL: nativeIsAvailable returned JNI_FALSE (check -rdynamic link flag)\n";
        return 1;
    }

    const jlong apm_handle = Java_app_linkpoint_viewer_voice_NativeVoiceApmBridge_nativeCreateAndConfigure(
        nullptr, nullptr,
        JNI_TRUE, JNI_TRUE, JNI_FALSE, JNI_TRUE, JNI_TRUE, JNI_TRUE, JNI_TRUE, JNI_TRUE, 2, JNI_FALSE, JNI_FALSE,
        48000, 1);
    if (apm_handle == 0) {
        std::cerr << "FAIL: nativeCreateAndConfigure returned 0\n";
        return 1;
    }

    linkpoint::bench::Blackhole bh;
    const uint64_t initial_state = bh.flush();

    constexpr int kIterations = 25000;

    auto run_create_and_configure = [&]() -> uint64_t {
        uint64_t acc = 0;
        for (int i = 0; i < kIterations; ++i) {
            const jlong h = Java_app_linkpoint_viewer_voice_NativeVoiceApmBridge_nativeCreateAndConfigure(
                nullptr, nullptr,
                JNI_TRUE, JNI_TRUE, JNI_FALSE, JNI_TRUE, JNI_TRUE, JNI_TRUE, JNI_TRUE, JNI_TRUE,
                static_cast<jint>(i & 3), JNI_FALSE, JNI_FALSE, 48000, 1);
            acc += static_cast<uint64_t>(h);
        }
        return acc;
    };

    auto run_apply_config = [&]() -> uint64_t {
        uint64_t acc = 0;
        for (int i = 0; i < kIterations; ++i) {
            const jboolean ok = Java_app_linkpoint_viewer_voice_NativeVoiceApmBridge_nativeApplyConfig(
                nullptr, nullptr, apm_handle,
                JNI_TRUE, JNI_TRUE, JNI_FALSE, JNI_TRUE, JNI_TRUE, JNI_TRUE, JNI_TRUE, JNI_TRUE,
                static_cast<jint>(i & 3), JNI_FALSE, JNI_FALSE, 48000, 1);
            acc += static_cast<uint64_t>(ok);
        }
        return acc;
    };

    // Warmup
    for (int i = 0; i < 5; ++i) {
        bh.consume(run_create_and_configure());
        bh.consume(run_apply_config());
    }

    constexpr int kSamples = 30;
    std::vector<int64_t> create_ns(kSamples);
    std::vector<int64_t> apply_ns(kSamples);

    for (int s = 0; s < kSamples; ++s) {
        const auto t0 = std::chrono::steady_clock::now();
        bh.consume(run_create_and_configure());
        const auto t1 = std::chrono::steady_clock::now();
        create_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t1 - t0).count();

        const auto t2 = std::chrono::steady_clock::now();
        bh.consume(run_apply_config());
        const auto t3 = std::chrono::steady_clock::now();
        apply_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t3 - t2).count();
    }

    if (bh.flush() == initial_state) {
        std::cerr << "FAIL: blackhole did not advance\n";
        return 1;
    }

    const std::vector<linkpoint::bench::BenchmarkCaseResult> results = {
        linkpoint::bench::summarize_nanos(kSuiteName, "create_and_configure_25000_calls", create_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "apply_config_25000_calls", apply_ns),
    };
    if (!linkpoint::bench::write_suite_report_json(report_path, kSuiteName, results)) {
        return 1;
    }
    std::cout << "NativeVoiceApmBenchmark wrote " << results.size() << " metrics to " << report_path << "\n";
    return 0;
}
