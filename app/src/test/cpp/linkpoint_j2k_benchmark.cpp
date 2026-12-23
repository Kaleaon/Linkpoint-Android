#include "linkpoint_j2k.h"
#include "linkpoint_native_benchmark_json.h"

#include <openjpeg.h>

#include <chrono>
#include <cstdint>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <string>
#include <vector>

namespace fs = std::filesystem;

namespace {

constexpr const char* kSuiteName = "NativeJ2kBenchmark";

bool read_file(const fs::path& path, std::vector<uint8_t>* out) {
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    if (!in) return false;
    const auto sz = in.tellg();
    if (sz < 0) return false;
    out->resize(static_cast<size_t>(sz));
    in.seekg(0);
    return static_cast<bool>(in.read(reinterpret_cast<char*>(out->data()), sz));
}

struct VecWriteStream {
    std::vector<uint8_t> data;
    size_t pos = 0;
};

OPJ_SIZE_T vec_write(void* p_buffer, OPJ_SIZE_T p_nb_bytes, void* p_user_data) {
    auto* st = static_cast<VecWriteStream*>(p_user_data);
    const size_t end = st->pos + static_cast<size_t>(p_nb_bytes);
    if (end > st->data.size()) {
        st->data.resize(end);
    }
    std::memcpy(st->data.data() + st->pos, p_buffer, static_cast<size_t>(p_nb_bytes));
    st->pos = end;
    return p_nb_bytes;
}

OPJ_OFF_T vec_skip(OPJ_OFF_T p_nb_bytes, void* p_user_data) {
    auto* st = static_cast<VecWriteStream*>(p_user_data);
    if (p_nb_bytes < 0) return -1;
    st->pos += static_cast<size_t>(p_nb_bytes);
    if (st->pos > st->data.size()) {
        st->data.resize(st->pos);
    }
    return p_nb_bytes;
}

OPJ_BOOL vec_seek(OPJ_OFF_T p_nb_bytes, void* p_user_data) {
    auto* st = static_cast<VecWriteStream*>(p_user_data);
    if (p_nb_bytes < 0) return OPJ_FALSE;
    st->pos = static_cast<size_t>(p_nb_bytes);
    if (st->pos > st->data.size()) {
        st->data.resize(st->pos);
    }
    return OPJ_TRUE;
}

bool encode_synthetic_j2k(int32_t width, int32_t height, std::vector<uint8_t>* out_codestream) {
    opj_cparameters_t params;
    opj_set_default_encoder_parameters(&params);
    params.tcp_numlayers = 1;
    params.tcp_rates[0] = 10.0f;
    params.cp_disto_alloc = 1;
    params.numresolution = 6;
    params.irreversible = 1;

    opj_image_cmptparm_t cmpt[3]{};
    for (int i = 0; i < 3; ++i) {
        cmpt[i].dx = 1;
        cmpt[i].dy = 1;
        cmpt[i].w = static_cast<OPJ_UINT32>(width);
        cmpt[i].h = static_cast<OPJ_UINT32>(height);
        cmpt[i].prec = 8;
        cmpt[i].sgnd = 0;
    }

    opj_image_t* image = opj_image_create(3, cmpt, OPJ_CLRSPC_SRGB);
    if (image == nullptr) return false;
    image->x0 = 0;
    image->y0 = 0;
    image->x1 = static_cast<OPJ_UINT32>(width);
    image->y1 = static_cast<OPJ_UINT32>(height);

    for (int32_t y = 0; y < height; ++y) {
        for (int32_t x = 0; x < width; ++x) {
            const size_t idx = static_cast<size_t>(y) * static_cast<size_t>(width) + static_cast<size_t>(x);
            const uint32_t hash = static_cast<uint32_t>(x * 73856093u) ^ static_cast<uint32_t>(y * 19349663u);
            image->comps[0].data[idx] = static_cast<OPJ_INT32>(((x * 255) / width + (hash & 31u)) & 0xFFu);
            image->comps[1].data[idx] = static_cast<OPJ_INT32>(((y * 255) / height + ((hash >> 5) & 31u)) & 0xFFu);
            image->comps[2].data[idx] = static_cast<OPJ_INT32>((((x ^ y) * 3) + ((hash >> 10) & 31u)) & 0xFFu);
        }
    }

    opj_codec_t* codec = opj_create_compress(OPJ_CODEC_J2K);
    if (codec == nullptr) {
        opj_image_destroy(image);
        return false;
    }
    if (!opj_setup_encoder(codec, &params, image)) {
        opj_destroy_codec(codec);
        opj_image_destroy(image);
        return false;
    }

    VecWriteStream mem{};
    opj_stream_t* stream = opj_stream_create(OPJ_J2K_STREAM_CHUNK_SIZE, OPJ_FALSE);
    if (stream == nullptr) {
        opj_destroy_codec(codec);
        opj_image_destroy(image);
        return false;
    }
    opj_stream_set_user_data(stream, &mem, nullptr);
    opj_stream_set_write_function(stream, vec_write);
    opj_stream_set_skip_function(stream, vec_skip);
    opj_stream_set_seek_function(stream, vec_seek);

    const bool ok = opj_start_compress(codec, image, stream) &&
                    opj_encode(codec, stream) &&
                    opj_end_compress(codec, stream);

    opj_stream_destroy(stream);
    opj_destroy_codec(codec);
    opj_image_destroy(image);
    if (!ok || mem.data.empty()) return false;
    *out_codestream = std::move(mem.data);
    return true;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 3) {
        std::cerr << "Usage: " << argv[0] << " <fixtures_dir> <report_json_path>\n";
        return 2;
    }
    const fs::path fixtures_dir(argv[1]);
    const fs::path report_path(argv[2]);

    const std::vector<std::string> fixture_names = {
        "sl_like.j2k",
        "irrev5.j2k",
        "rev5.j2k",
        "tiles_rpcl.j2k",
    };
    std::vector<std::vector<uint8_t>> fixtures;
    fixtures.reserve(fixture_names.size());
    for (const auto& name : fixture_names) {
        std::vector<uint8_t> bytes;
        if (!read_file(fixtures_dir / name, &bytes)) {
            std::cerr << "FAIL: unable to read fixture " << (fixtures_dir / name) << "\n";
            return 1;
        }
        fixtures.push_back(std::move(bytes));
    }

    std::vector<uint8_t> j2k_512;
    if (!encode_synthetic_j2k(512, 512, &j2k_512)) {
        std::cerr << "FAIL: unable to encode synthetic 512x512 J2K codestream\n";
        return 1;
    }

    linkpoint::bench::Blackhole bh;
    const uint64_t initial_state = bh.flush();

    auto run_decode_512 = [&](int32_t discard) -> uint64_t {
        linkpoint::j2k::DecodedImage img;
        const auto st = linkpoint::j2k::decode_j2k(
            j2k_512.data(), j2k_512.size(), discard, 16LL * 1024 * 1024, &img);
        if (st != linkpoint::j2k::Status::kOk || img.data.empty()) {
            std::cerr << "FAIL: decode_j2k(512x512, discard=" << discard << ") failed\n";
            std::exit(1);
        }
        return static_cast<uint64_t>(img.width) * static_cast<uint64_t>(img.height) + img.data[0] + img.data.back();
    };

    auto run_fixtures_batch = [&]() -> uint64_t {
        uint64_t acc = 0;
        for (const auto& buf : fixtures) {
            linkpoint::j2k::DecodedImage img;
            const auto st = linkpoint::j2k::decode_j2k(
                buf.data(), buf.size(), 0, 16LL * 1024 * 1024, &img);
            if (st != linkpoint::j2k::Status::kOk || img.data.empty()) {
                std::cerr << "FAIL: fixture decode_j2k failed\n";
                std::exit(1);
            }
            acc += static_cast<uint64_t>(img.data.size()) + img.data[0];
        }
        return acc;
    };

    // Warmup
    for (int i = 0; i < 4; ++i) {
        bh.consume(run_decode_512(0));
        bh.consume(run_decode_512(2));
        bh.consume(run_fixtures_batch());
    }

    constexpr int kSamples = 30;
    std::vector<int64_t> full_512_ns(kSamples);
    std::vector<int64_t> discard2_512_ns(kSamples);
    std::vector<int64_t> fixtures_ns(kSamples);

    for (int s = 0; s < kSamples; ++s) {
        const auto t0 = std::chrono::steady_clock::now();
        bh.consume(run_decode_512(0));
        const auto t1 = std::chrono::steady_clock::now();
        full_512_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t1 - t0).count();

        const auto t2 = std::chrono::steady_clock::now();
        uint64_t d2 = 0;
        for (int r = 0; r < 4; ++r) {
            d2 += run_decode_512(2);
        }
        const auto t3 = std::chrono::steady_clock::now();
        discard2_512_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t3 - t2).count();
        bh.consume(d2);

        const auto t4 = std::chrono::steady_clock::now();
        uint64_t fx = 0;
        for (int r = 0; r < 4; ++r) {
            fx += run_fixtures_batch();
        }
        const auto t5 = std::chrono::steady_clock::now();
        fixtures_ns[s] = std::chrono::duration_cast<std::chrono::nanoseconds>(t5 - t4).count();
        bh.consume(fx);
    }

    if (bh.flush() == initial_state) {
        std::cerr << "FAIL: blackhole did not advance\n";
        return 1;
    }

    const std::vector<linkpoint::bench::BenchmarkCaseResult> results = {
        linkpoint::bench::summarize_nanos(kSuiteName, "decode_512x512_rgb_full", full_512_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "decode_512x512_rgb_discard2_x4", discard2_512_ns),
        linkpoint::bench::summarize_nanos(kSuiteName, "decode_sl_fixtures_4x4", fixtures_ns),
    };
    if (!linkpoint::bench::write_suite_report_json(report_path, kSuiteName, results)) {
        return 1;
    }
    std::cout << "NativeJ2kBenchmark wrote " << results.size() << " metrics to " << report_path << "\n";
    return 0;
}
