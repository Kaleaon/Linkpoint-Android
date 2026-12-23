#include "linkpoint_native_benchmark_json.h"
#include "linkpoint_vorbis.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <filesystem>
#include <iostream>
#include <vector>

namespace {

constexpr const char* kSuiteName = "NativeVorbisBenchmark";
constexpr double kPi = 3.14159265358979323846;

std::vector<int16_t> generate_rich_pcm(size_t sample_count) {
    std::vector<int16_t> pcm(sample_count);
    for (size_t i = 0; i < sample_count; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(linkpoint::vorbis::kSecondLifeSampleRateHz);
        const double v = 0.45 * std::sin(2.0 * kPi * 440.0 * t) +
                         0.25 * std::sin(2.0 * kPi * 880.0 * t + 0.3) +
                         0.15 * std::sin(2.0 * kPi * 1320.0 * t + 1.1);
        const int32_t s = static_cast<int32_t>(std::lround(v * 32767.0));
        pcm[i] = static_cast<int16_t>(std::max(-32768, std::min(32767, s)));
    }
    return pcm;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 2) {
        std::cerr << "Usage: " << argv[0] << " <report_json_path>\n";
        return 2;
    }
    const std::filesystem::path report_path(argv[1]);

    const std::vector<int16_t> pcm_1s = generate_rich_pcm(static_cast<size_t>(linkpoint::vorbis::kSecondLifeSampleRateHz));
    const std::vector<int16_t> pcm_3s = generate_rich_pcm(static_cast<size_t>(linkpoint::vorbis::kSecondLifeSampleRateHz) * 3u);

    linkpoint::bench::Blackhole bh;
    const uint64_t initial_state = bh.flush();

    auto run_encode = [&](const std::vector<int16_t>& pcm) -> uint64_t {
        std::vector<uint8_t> ogg;
        const auto st = linkpoint::vorbis::encode_pcm16_mono_to_ogg_vorbis(
            pcm.data(),
            pcm.size(),
            linkpoint::vorbis::kSecondLifeSampleRateHz,
            linkpoint::vorbis::kDefaultVorbisQuality,
            &ogg);
        if (st != linkpoint::vorbis::Status::kOk || ogg.size() < 27) {
            std::cerr << "FAIL: vorbis encode failed with status=" << static_cast<int>(st) << "\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(ogg.size()) + ogg[0] + ogg.back();
    };

    // Warmup
    for (int i = 0; i < 3; ++i) {
        bh.consume(run_encode(pcm_1s));
        bh.consume(run_encode(pcm_3s));
    }

    constexpr int kSamples = 20;
    std::vector<int64_t> enc_1s_ns(kSamples);
    std::vector<int64_t> enc_3s_ns(kSamples);

    for (int s = 0; s < kSamples; ++s) {
        const auto t0 = std::chrono::steady_clock::now();
        bh.consume(run_encode(pcm_1s));
        const auto t1 = std::chrono::steady_clock::now();
        enc_1s_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t1 - t0).count();

        const auto t2 = std::chrono::steady_clock::now();
        bh.consume(run_encode(pcm_3s));
        const auto t3 = std::chrono::steady_clock::now();
        enc_3s_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t3 - t2).count();
    }

    if (bh.flush() == initial_state) {
        std::cerr << "FAIL: blackhole did not advance\n";
        return 1;
    }

    const std::vector<linkpoint::bench::BenchmarkCaseResult> results = {
        linkpoint::bench::summarize_nanos(kSuiteName, "encode_1s_44100hz_mono_ogg_q04", enc_1s_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "encode_3s_44100hz_mono_ogg_q04", enc_3s_ns),
    };
    if (!linkpoint::bench::write_suite_report_json(report_path, kSuiteName, results)) {
        return 1;
    }
    std::cout << "NativeVorbisBenchmark wrote " << results.size() << " metrics to " << report_path << "\n";
    return 0;
}
