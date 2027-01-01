#include "linkpoint_native_benchmark_json.h"
#include "linkpoint_texcomp.h"

#include <chrono>
#include <cstdint>
#include <cstdlib>
#include <filesystem>
#include <iostream>
#include <vector>

namespace {

constexpr const char* kSuiteName = "NativeTexcompBenchmark";

std::vector<uint8_t> build_deterministic_rgba(int32_t width, int32_t height) {
    std::vector<uint8_t> rgba(static_cast<size_t>(width) * static_cast<size_t>(height) * 4u);
    for (int32_t y = 0; y < height; ++y) {
        for (int32_t x = 0; x < width; ++x) {
            const size_t idx = (static_cast<size_t>(y) * static_cast<size_t>(width) + static_cast<size_t>(x)) * 4u;
            const uint32_t h = static_cast<uint32_t>(x * 2654435761u) ^ static_cast<uint32_t>(y * 2246822519u);
            rgba[idx + 0] = static_cast<uint8_t>(((x * 255) / width + (h & 31u)) & 0xFFu);
            rgba[idx + 1] = static_cast<uint8_t>(((y * 255) / height + ((h >> 5) & 31u)) & 0xFFu);
            rgba[idx + 2] = static_cast<uint8_t>((((x + y) * 127) / width + ((h >> 10) & 31u)) & 0xFFu);
            rgba[idx + 3] = ((x + y) & 15) == 0 ? static_cast<uint8_t>(180u) : static_cast<uint8_t>(255u);
        }
    }
    return rgba;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 2) {
        std::cerr << "Usage: " << argv[0] << " <report_json_path>\n";
        return 2;
    }
    const std::filesystem::path report_path(argv[1]);

    constexpr int32_t kWidth = 256;
    constexpr int32_t kHeight = 256;
    const std::vector<uint8_t> rgba = build_deterministic_rgba(kWidth, kHeight);
    std::vector<uint8_t> astc_out(
        linkpoint::texcomp::compressed_level_bytes(kWidth, kHeight, linkpoint::texcomp::Format::kAstc4x4));
    std::vector<uint8_t> astc_6x6_out(
        linkpoint::texcomp::compressed_level_bytes(kWidth, kHeight, linkpoint::texcomp::Format::kAstc6x6));
    std::vector<uint8_t> astc_8x8_out(
        linkpoint::texcomp::compressed_level_bytes(kWidth, kHeight, linkpoint::texcomp::Format::kAstc8x8));
    std::vector<uint8_t> etc2_out(
        linkpoint::texcomp::compressed_level_bytes(kWidth, kHeight, linkpoint::texcomp::Format::kEtc2EacRgba8));
    std::vector<uint8_t> mip_out(static_cast<size_t>(kWidth / 2) * static_cast<size_t>(kHeight / 2) * 4u);

    linkpoint::bench::Blackhole bh;
    const uint64_t initial_state = bh.flush();

    auto run_astc = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), kWidth, kHeight, linkpoint::texcomp::Format::kAstc4x4, astc_out.data(), astc_out.size())) {
            std::cerr << "FAIL: ASTC4x4 compression failed\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(astc_out[0]) + astc_out[astc_out.size() / 2] + astc_out.back();
    };

    auto run_astc_6x6 = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), kWidth, kHeight, linkpoint::texcomp::Format::kAstc6x6, astc_6x6_out.data(), astc_6x6_out.size())) {
            std::cerr << "FAIL: ASTC6x6 compression failed\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(astc_6x6_out[0]) + astc_6x6_out[astc_6x6_out.size() / 2] + astc_6x6_out.back();
    };

    auto run_astc_8x8 = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), kWidth, kHeight, linkpoint::texcomp::Format::kAstc8x8, astc_8x8_out.data(), astc_8x8_out.size())) {
            std::cerr << "FAIL: ASTC8x8 compression failed\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(astc_8x8_out[0]) + astc_8x8_out[astc_8x8_out.size() / 2] + astc_8x8_out.back();
    };

    auto run_etc2 = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), kWidth, kHeight, linkpoint::texcomp::Format::kEtc2EacRgba8, etc2_out.data(), etc2_out.size())) {
            std::cerr << "FAIL: ETC2 EAC RGBA8 compression failed\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(etc2_out[0]) + etc2_out[etc2_out.size() / 2] + etc2_out.back();
    };

    auto run_downsample_srgb = [&]() -> uint64_t {
        uint64_t acc = 0;
        for (int i = 0; i < 16; ++i) {
            linkpoint::texcomp::downsample_rgba_2x2(
                rgba.data(), kWidth, kHeight, mip_out.data(), linkpoint::texcomp::Usage::kSrgbColor);
            acc += mip_out[0] + mip_out.back();
        }
        return acc;
    };

    // Warmup
    for (int i = 0; i < 4; ++i) {
        bh.consume(run_astc());
        bh.consume(run_astc_6x6());
        bh.consume(run_astc_8x8());
        bh.consume(run_etc2());
        bh.consume(run_downsample_srgb());
    }

    constexpr int kSamples = 30;
    std::vector<int64_t> astc_ns(kSamples);
    std::vector<int64_t> astc_6x6_ns(kSamples);
    std::vector<int64_t> astc_8x8_ns(kSamples);
    std::vector<int64_t> etc2_ns(kSamples);
    std::vector<int64_t> downsample_ns(kSamples);

    for (int s = 0; s < kSamples; ++s) {
        const auto t0 = std::chrono::steady_clock::now();
        bh.consume(run_astc());
        const auto t1 = std::chrono::steady_clock::now();
        astc_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t1 - t0).count();

        const auto t_6x6_0 = std::chrono::steady_clock::now();
        bh.consume(run_astc_6x6());
        const auto t_6x6_1 = std::chrono::steady_clock::now();
        astc_6x6_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t_6x6_1 - t_6x6_0).count();

        const auto t_8x8_0 = std::chrono::steady_clock::now();
        bh.consume(run_astc_8x8());
        const auto t_8x8_1 = std::chrono::steady_clock::now();
        astc_8x8_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t_8x8_1 - t_8x8_0).count();

        const auto t2 = std::chrono::steady_clock::now();
        bh.consume(run_etc2());
        const auto t3 = std::chrono::steady_clock::now();
        etc2_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t3 - t2).count();

        const auto t4 = std::chrono::steady_clock::now();
        bh.consume(run_downsample_srgb());
        const auto t5 = std::chrono::steady_clock::now();
        downsample_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t5 - t4).count();
    }

    if (bh.flush() == initial_state) {
        std::cerr << "FAIL: blackhole did not advance\n";
        return 1;
    }

    const std::vector<linkpoint::bench::BenchmarkCaseResult> results = {
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_astc_4x4", astc_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_astc_6x6", astc_6x6_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_astc_8x8", astc_8x8_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_etc2_eac_rgba8", etc2_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "downsample_256x256_srgb_x16", downsample_ns),
    };
    if (!linkpoint::bench::write_suite_report_json(report_path, kSuiteName, results)) {
        return 1;
    }
    std::cout << "NativeTexcompBenchmark wrote " << results.size() << " metrics to " << report_path << "\n";
    return 0;
}
