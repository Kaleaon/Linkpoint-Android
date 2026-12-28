#include "linkpoint_native_benchmark_json.h"
#include "linkpoint_occlusion.h"

#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <filesystem>
#include <iostream>
#include <vector>

namespace {

constexpr const char* kSuiteName = "NativeOcclusionBenchmark";

void build_z_up_view_proj(
    float eye_x,
    float eye_y,
    float eye_z,
    float fwd_x,
    float fwd_y,
    float fwd_z,
    float up_x,
    float up_y,
    float up_z,
    float fov_y_deg,
    float aspect,
    float near_z,
    float far_z,
    float out_m[16]) {
    const float fl = std::sqrt(fwd_x * fwd_x + fwd_y * fwd_y + fwd_z * fwd_z);
    const float fx_v = fwd_x / fl, fy_v = fwd_y / fl, fz_v = fwd_z / fl;
    float rx = fy_v * up_z - fz_v * up_y;
    float ry = fz_v * up_x - fx_v * up_z;
    float rz = fx_v * up_y - fy_v * up_x;
    const float rl = std::sqrt(rx * rx + ry * ry + rz * rz);
    rx /= rl;
    ry /= rl;
    rz /= rl;
    const float ux = ry * fz_v - rz * fy_v;
    const float uy = rz * fx_v - rx * fz_v;
    const float uz = rx * fy_v - ry * fx_v;

    const float half_rad = fov_y_deg * 0.5f * 3.14159265358979323846f / 180.0f;
    const float fy = 1.0f / std::tan(half_rad);
    const float fx = fy / aspect;
    const float a = far_z / (far_z - near_z);
    const float b = -(near_z * far_z) / (far_z - near_z);

    const float tx = -(rx * eye_x + ry * eye_y + rz * eye_z);
    const float ty = -(ux * eye_x + uy * eye_y + uz * eye_z);
    const float tz = -(fx_v * eye_x + fy_v * eye_y + fz_v * eye_z);

    out_m[0] = rx * fx;
    out_m[1] = ux * fy;
    out_m[2] = fx_v * a;
    out_m[3] = fx_v;
    out_m[4] = ry * fx;
    out_m[5] = uy * fy;
    out_m[6] = fy_v * a;
    out_m[7] = fy_v;
    out_m[8] = rz * fx;
    out_m[9] = uz * fy;
    out_m[10] = fz_v * a;
    out_m[11] = fz_v;
    out_m[12] = tx * fx;
    out_m[13] = ty * fy;
    out_m[14] = tz * a + b;
    out_m[15] = tz;
}

void write_aabb(float* dst, float cx, float cy, float cz, float hx, float hy, float hz) {
    dst[0] = cx;
    dst[1] = cy;
    dst[2] = cz;
    dst[3] = hx;
    dst[4] = 0.0f;
    dst[5] = 0.0f;
    dst[6] = 0.0f;
    dst[7] = hy;
    dst[8] = 0.0f;
    dst[9] = 0.0f;
    dst[10] = 0.0f;
    dst[11] = hz;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 2) {
        std::cerr << "Usage: " << argv[0] << " <report_json_path>\n";
        return 2;
    }
    const std::filesystem::path report_path(argv[1]);

    const int32_t w = linkpoint::occlusion::kDefaultWidth;
    const int32_t h = linkpoint::occlusion::kDefaultHeight;
    const int32_t hiz_count = linkpoint::occlusion::hiz_pyramid_float_count(w, h);
    if (hiz_count <= 0) {
        std::cerr << "FAIL: invalid Hi-Z pyramid size\n";
        return 1;
    }

    float vp[16];
    build_z_up_view_proj(0.0f, 0.0f, 2.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 60.0f, 16.0f / 9.0f, 0.1f, 256.0f, vp);

    constexpr int32_t kOccluderCount = 128;
    constexpr int32_t kTestBoxCount = 1000;
    std::vector<float> occluders(static_cast<size_t>(kOccluderCount) * linkpoint::occlusion::kBoxStrideFloats);
    for (int32_t i = 0; i < kOccluderCount; ++i) {
        const float x = static_cast<float>((i % 16) - 8) * 3.0f;
        const float y = 10.0f + static_cast<float>(i / 16) * 6.0f;
        write_aabb(occluders.data() + i * linkpoint::occlusion::kBoxStrideFloats, x, y, 2.5f, 1.5f, 0.3f, 2.5f);
    }

    std::vector<float> test_boxes(static_cast<size_t>(kTestBoxCount) * linkpoint::occlusion::kBoxStrideFloats);
    for (int32_t i = 0; i < kTestBoxCount; ++i) {
        const float x = static_cast<float>((i % 25) - 12) * 2.0f;
        const float y = 15.0f + static_cast<float>(i / 25) * 3.0f;
        write_aabb(test_boxes.data() + i * linkpoint::occlusion::kBoxStrideFloats, x, y, 2.0f, 0.6f, 0.6f, 1.0f);
    }

    std::vector<float> hiz(static_cast<size_t>(hiz_count), 1.0f);
    std::vector<uint8_t> out(static_cast<size_t>(kTestBoxCount), 0);

    linkpoint::bench::Blackhole bh;
    const uint64_t initial_state = bh.flush();

    auto run_rasterize = [&]() -> uint64_t {
        const int32_t rasterized = linkpoint::occlusion::rasterize_occluders_and_build_hiz(
            w, h, vp, occluders.data(), kOccluderCount, hiz.data(), hiz_count);
        if (rasterized <= 0) {
            std::cerr << "FAIL: rasterize_occluders_and_build_hiz returned " << rasterized << "\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(rasterized) +
            static_cast<uint64_t>(hiz[static_cast<size_t>((h / 2) * w + (w / 2))] * 1000.0f);
    };

    auto run_test_boxes = [&]() -> uint64_t {
        const int32_t occluded = linkpoint::occlusion::test_boxes_against_hiz(
            w, h, vp, hiz.data(), hiz_count, test_boxes.data(), kTestBoxCount, out.data());
        if (occluded <= 0) {
            std::cerr << "FAIL: test_boxes_against_hiz returned " << occluded << "\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(occluded) + static_cast<uint64_t>(out[0]) + static_cast<uint64_t>(out.back());
    };

    // Warmup
    for (int i = 0; i < 8; ++i) {
        bh.consume(run_rasterize());
        bh.consume(run_test_boxes());
    }

    constexpr int kSamples = 30;
    constexpr int kBatch = 16;
    std::vector<int64_t> rasterize_ns(kSamples);
    std::vector<int64_t> test_boxes_ns(kSamples);
    std::vector<int64_t> full_pass_ns(kSamples);

    for (int s = 0; s < kSamples; ++s) {
        const auto t0 = std::chrono::steady_clock::now();
        for (int b = 0; b < kBatch; ++b) {
            bh.consume(run_rasterize());
        }
        const auto t1 = std::chrono::steady_clock::now();
        rasterize_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t1 - t0).count() / kBatch;

        const auto t2 = std::chrono::steady_clock::now();
        for (int b = 0; b < kBatch; ++b) {
            bh.consume(run_test_boxes());
        }
        const auto t3 = std::chrono::steady_clock::now();
        test_boxes_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t3 - t2).count() / kBatch;

        const auto t4 = std::chrono::steady_clock::now();
        for (int b = 0; b < kBatch; ++b) {
            bh.consume(run_rasterize());
            bh.consume(run_test_boxes());
        }
        const auto t5 = std::chrono::steady_clock::now();
        full_pass_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t5 - t4).count() / kBatch;
    }

    if (bh.flush() == initial_state) {
        std::cerr << "FAIL: blackhole did not advance\n";
        return 1;
    }

    const std::vector<linkpoint::bench::BenchmarkCaseResult> results = {
        linkpoint::bench::summarize_nanos(kSuiteName, "rasterize_128_occluders_hiz_256x128", rasterize_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "test_1000_boxes_against_hiz_256x128", test_boxes_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "full_pass_128_occluders_1000_boxes", full_pass_ns),
    };
    if (!linkpoint::bench::write_suite_report_json(report_path, kSuiteName, results)) {
        return 1;
    }
    std::cout << "NativeOcclusionBenchmark wrote " << results.size() << " metrics to " << report_path << "\n";
    return 0;
}
