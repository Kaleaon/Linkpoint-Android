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

struct TexcompSamples {
    std::vector<int64_t> astc_ns;
    std::vector<int64_t> astc_6x6_ns;
    std::vector<int64_t> astc_8x8_ns;
    std::vector<int64_t> etc2_ns;
    std::vector<int64_t> etc2_rgb8_ns;
    std::vector<int64_t> eac_rg11_ns;
    std::vector<int64_t> downsample_ns;
};

TexcompSamples benchmark_dimensions(
    int32_t width,
    int32_t height,
    int downsample_iters,
    int samples,
    bool include_astc_6x6_8x8,
    linkpoint::bench::Blackhole& bh) {
    const std::vector<uint8_t> rgba = build_deterministic_rgba(width, height);
    const size_t astc_bytes =
        linkpoint::texcomp::compressed_level_bytes(width, height, linkpoint::texcomp::Format::kAstc4x4);
    const size_t astc_6x6_bytes = include_astc_6x6_8x8
        ? linkpoint::texcomp::compressed_level_bytes(width, height, linkpoint::texcomp::Format::kAstc6x6)
        : 0u;
    const size_t astc_8x8_bytes = include_astc_6x6_8x8
        ? linkpoint::texcomp::compressed_level_bytes(width, height, linkpoint::texcomp::Format::kAstc8x8)
        : 0u;
    const size_t etc2_bytes =
        linkpoint::texcomp::compressed_level_bytes(width, height, linkpoint::texcomp::Format::kEtc2EacRgba8);
    const size_t etc2_rgb8_bytes =
        linkpoint::texcomp::compressed_level_bytes(width, height, linkpoint::texcomp::Format::kEtc2Rgb8);
    const size_t eac_rg11_bytes =
        linkpoint::texcomp::compressed_level_bytes(width, height, linkpoint::texcomp::Format::kEacRg11);
    const size_t mip_bytes =
        static_cast<size_t>(width / 2) * static_cast<size_t>(height / 2) * 4u;
    if (rgba.size() != static_cast<size_t>(width) * static_cast<size_t>(height) * 4u ||
        astc_bytes == 0 || etc2_bytes == 0 || etc2_rgb8_bytes == 0 || eac_rg11_bytes == 0 || mip_bytes == 0 ||
        (include_astc_6x6_8x8 && (astc_6x6_bytes == 0 || astc_8x8_bytes == 0))) {
        std::cerr << "FAIL: invalid texcomp benchmark dimensions " << width << "x" << height << "\n";
        std::exit(1);
    }

    std::vector<uint8_t> astc_out(astc_bytes);
    std::vector<uint8_t> astc_6x6_out(astc_6x6_bytes);
    std::vector<uint8_t> astc_8x8_out(astc_8x8_bytes);
    std::vector<uint8_t> etc2_out(etc2_bytes);
    std::vector<uint8_t> etc2_rgb8_out(etc2_rgb8_bytes);
    std::vector<uint8_t> eac_rg11_out(eac_rg11_bytes);
    std::vector<uint8_t> mip_out(mip_bytes);

    auto run_astc = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), width, height, linkpoint::texcomp::Format::kAstc4x4, astc_out.data(), astc_out.size())) {
            std::cerr << "FAIL: ASTC4x4 compression failed for " << width << "x" << height << "\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(astc_out[0]) + astc_out[astc_out.size() / 2] + astc_out.back();
    };

    auto run_astc_6x6 = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), width, height, linkpoint::texcomp::Format::kAstc6x6, astc_6x6_out.data(), astc_6x6_out.size())) {
            std::cerr << "FAIL: ASTC6x6 compression failed for " << width << "x" << height << "\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(astc_6x6_out[0]) + astc_6x6_out[astc_6x6_out.size() / 2] + astc_6x6_out.back();
    };

    auto run_astc_8x8 = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), width, height, linkpoint::texcomp::Format::kAstc8x8, astc_8x8_out.data(), astc_8x8_out.size())) {
            std::cerr << "FAIL: ASTC8x8 compression failed for " << width << "x" << height << "\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(astc_8x8_out[0]) + astc_8x8_out[astc_8x8_out.size() / 2] + astc_8x8_out.back();
    };

    auto run_etc2 = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), width, height, linkpoint::texcomp::Format::kEtc2EacRgba8, etc2_out.data(), etc2_out.size())) {
            std::cerr << "FAIL: ETC2 EAC RGBA8 compression failed for " << width << "x" << height << "\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(etc2_out[0]) + etc2_out[etc2_out.size() / 2] + etc2_out.back();
    };

    auto run_etc2_rgb8 = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), width, height, linkpoint::texcomp::Format::kEtc2Rgb8, etc2_rgb8_out.data(), etc2_rgb8_out.size())) {
            std::cerr << "FAIL: ETC2 RGB8 compression failed for " << width << "x" << height << "\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(etc2_rgb8_out[0]) + etc2_rgb8_out[etc2_rgb8_out.size() / 2] + etc2_rgb8_out.back();
    };

    auto run_eac_rg11 = [&]() -> uint64_t {
        if (!linkpoint::texcomp::compress_level_rgba(
                rgba.data(), width, height, linkpoint::texcomp::Format::kEacRg11, eac_rg11_out.data(), eac_rg11_out.size())) {
            std::cerr << "FAIL: EAC RG11 compression failed for " << width << "x" << height << "\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(eac_rg11_out[0]) + eac_rg11_out[eac_rg11_out.size() / 2] + eac_rg11_out.back();
    };

    auto run_downsample_srgb = [&]() -> uint64_t {
        uint64_t acc = 0;
        for (int i = 0; i < downsample_iters; ++i) {
            linkpoint::texcomp::downsample_rgba_2x2(
                rgba.data(), width, height, mip_out.data(), linkpoint::texcomp::Usage::kSrgbColor);
            acc += mip_out[0] + mip_out.back();
        }
        return acc;
    };

    // Warmup
    for (int i = 0; i < 4; ++i) {
        bh.consume(run_astc());
        if (include_astc_6x6_8x8) {
            bh.consume(run_astc_6x6());
            bh.consume(run_astc_8x8());
        }
        bh.consume(run_etc2());
        bh.consume(run_etc2_rgb8());
        bh.consume(run_eac_rg11());
        bh.consume(run_downsample_srgb());
    }

    TexcompSamples out;
    out.astc_ns.resize(static_cast<size_t>(samples));
    if (include_astc_6x6_8x8) {
        out.astc_6x6_ns.resize(static_cast<size_t>(samples));
        out.astc_8x8_ns.resize(static_cast<size_t>(samples));
    }
    out.etc2_ns.resize(static_cast<size_t>(samples));
    out.etc2_rgb8_ns.resize(static_cast<size_t>(samples));
    out.eac_rg11_ns.resize(static_cast<size_t>(samples));
    out.downsample_ns.resize(static_cast<size_t>(samples));

    for (int s = 0; s < samples; ++s) {
        const auto t0 = std::chrono::steady_clock::now();
        bh.consume(run_astc());
        const auto t1 = std::chrono::steady_clock::now();
        out.astc_ns[static_cast<size_t>(s)] =
            std::chrono::duration_cast<std::chrono::nanoseconds>(t1 - t0).count();

        if (include_astc_6x6_8x8) {
            const auto t_6x6_0 = std::chrono::steady_clock::now();
            bh.consume(run_astc_6x6());
            const auto t_6x6_1 = std::chrono::steady_clock::now();
            out.astc_6x6_ns[static_cast<size_t>(s)] =
                std::chrono::duration_cast<std::chrono::nanoseconds>(t_6x6_1 - t_6x6_0).count();

            const auto t_8x8_0 = std::chrono::steady_clock::now();
            bh.consume(run_astc_8x8());
            const auto t_8x8_1 = std::chrono::steady_clock::now();
            out.astc_8x8_ns[static_cast<size_t>(s)] =
                std::chrono::duration_cast<std::chrono::nanoseconds>(t_8x8_1 - t_8x8_0).count();
        }

        const auto t2 = std::chrono::steady_clock::now();
        bh.consume(run_etc2());
        const auto t3 = std::chrono::steady_clock::now();
        out.etc2_ns[static_cast<size_t>(s)] =
            std::chrono::duration_cast<std::chrono::nanoseconds>(t3 - t2).count();

        const auto t_etc2_rgb0 = std::chrono::steady_clock::now();
        bh.consume(run_etc2_rgb8());
        const auto t_etc2_rgb1 = std::chrono::steady_clock::now();
        out.etc2_rgb8_ns[static_cast<size_t>(s)] =
            std::chrono::duration_cast<std::chrono::nanoseconds>(t_etc2_rgb1 - t_etc2_rgb0).count();

        const auto t_eac0 = std::chrono::steady_clock::now();
        bh.consume(run_eac_rg11());
        const auto t_eac1 = std::chrono::steady_clock::now();
        out.eac_rg11_ns[static_cast<size_t>(s)] =
            std::chrono::duration_cast<std::chrono::nanoseconds>(t_eac1 - t_eac0).count();

        const auto t4 = std::chrono::steady_clock::now();
        bh.consume(run_downsample_srgb());
        const auto t5 = std::chrono::steady_clock::now();
        out.downsample_ns[static_cast<size_t>(s)] =
            std::chrono::duration_cast<std::chrono::nanoseconds>(t5 - t4).count();
    }

    return out;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 2) {
        std::cerr << "Usage: " << argv[0] << " <report_json_path>\n";
        return 2;
    }
    const std::filesystem::path report_path(argv[1]);

    linkpoint::bench::Blackhole bh;
    const uint64_t initial_state = bh.flush();

    constexpr int kSamples = 30;
    const TexcompSamples samples_256 = benchmark_dimensions(256, 256, 16, kSamples, true, bh);
    const TexcompSamples samples_1024 = benchmark_dimensions(1024, 1024, 1, kSamples, false, bh);

    if (bh.flush() == initial_state) {
        std::cerr << "FAIL: blackhole did not advance\n";
        return 1;
    }

    const std::vector<linkpoint::bench::BenchmarkCaseResult> results = {
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_astc_4x4", samples_256.astc_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_astc_6x6", samples_256.astc_6x6_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_astc_8x8", samples_256.astc_8x8_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_etc2_eac_rgba8", samples_256.etc2_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_etc2_rgb8", samples_256.etc2_rgb8_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_256x256_eac_rg11", samples_256.eac_rg11_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "downsample_256x256_srgb_x16", samples_256.downsample_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_1024x1024_astc_4x4", samples_1024.astc_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_1024x1024_etc2_eac_rgba8", samples_1024.etc2_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_1024x1024_etc2_rgb8", samples_1024.etc2_rgb8_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "compress_1024x1024_eac_rg11", samples_1024.eac_rg11_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "downsample_1024x1024_srgb", samples_1024.downsample_ns),
    };
    if (!linkpoint::bench::write_suite_report_json(report_path, kSuiteName, results)) {
        return 1;
    }
    std::cout << "NativeTexcompBenchmark wrote " << results.size() << " metrics to " << report_path << "\n";
    return 0;
}
