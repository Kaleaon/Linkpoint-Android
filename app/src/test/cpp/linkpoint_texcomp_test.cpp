#include "linkpoint_texcomp.h"

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>

namespace {

uint64_t load_le64(const uint8_t* src) {
    uint64_t v = 0;
    for (int i = 0; i < 8; ++i) {
        v |= static_cast<uint64_t>(src[i]) << (i * 8);
    }
    return v;
}

uint64_t reverse_bits_u64(uint64_t v) {
    v = ((v >> 1) & 0x5555555555555555ULL) | ((v & 0x5555555555555555ULL) << 1);
    v = ((v >> 2) & 0x3333333333333333ULL) | ((v & 0x3333333333333333ULL) << 2);
    v = ((v >> 4) & 0x0F0F0F0F0F0F0F0FULL) | ((v & 0x0F0F0F0F0F0F0F0FULL) << 4);
    v = ((v >> 8) & 0x00FF00FF00FF00FFULL) | ((v & 0x00FF00FF00FF00FFULL) << 8);
    v = ((v >> 16) & 0x0000FFFF0000FFFFULL) | ((v & 0x0000FFFF0000FFFFULL) << 16);
    return (v >> 32) | (v << 32);
}

#define CHECK(cond, msg)                                                      \
    do {                                                                      \
        if (!(cond)) {                                                        \
            std::fprintf(stderr, "FAIL (%s:%d): %s\n", __FILE__, __LINE__, msg); \
            std::exit(1);                                                     \
        }                                                                     \
    } while (0)

void test_opposing_channel_opaque_block() {
    uint8_t block[64];
    for (int i = 0; i < 16; ++i) {
        uint8_t* p = block + i * 4;
        if (i < 8) {
            p[0] = 200;
            p[1] = 55;
            p[2] = 128;
            p[3] = 255;
        } else {
            p[0] = 55;
            p[1] = 200;
            p[2] = 128;
            p[3] = 255;
        }
    }

    uint8_t out[16] = {};
    CHECK(
        linkpoint::texcomp::compress_level_rgba(
            block, 4, 4, linkpoint::texcomp::Format::kAstc4x4, out, sizeof(out)),
        "compress_level_rgba succeeded for opposing-channel opaque block");

    const uint64_t lo = load_le64(out);
    const uint64_t hi = load_le64(out + 8);

    // Block mode 0x053, CEM 8 (LDR RGB direct).
    CHECK((lo & 0x7FFULL) == 0x053ULL, "expected opaque ASTC block mode 0x053");
    CHECK(((lo >> 13) & 0xFULL) == 8ULL, "expected CEM 8");

    const uint8_t e0_r = static_cast<uint8_t>((lo >> 17) & 0xFFULL);
    const uint8_t e1_r = static_cast<uint8_t>((lo >> 25) & 0xFFULL);
    const uint8_t e0_g = static_cast<uint8_t>((lo >> 33) & 0xFFULL);
    const uint8_t e1_g = static_cast<uint8_t>((lo >> 41) & 0xFFULL);
    const uint8_t e0_b = static_cast<uint8_t>((lo >> 49) & 0xFFULL);
    const uint8_t e1_b = static_cast<uint8_t>(((lo >> 57) & 0x7FULL) | ((hi & 1ULL) << 7));

    CHECK(e0_r != e1_r && e0_g != e1_g, "opposing-channel block must produce distinct R/G endpoints");
    CHECK((e0_r == 200 && e0_g == 55 && e1_r == 55 && e1_g == 200) ||
              (e0_r == 55 && e0_g == 200 && e1_r == 200 && e1_g == 55),
          "endpoints must match the two opposing colors");
    CHECK(e0_b == 128 && e1_b == 128, "blue channel preserved");
    CHECK(static_cast<int>(e1_r) + e1_g + e1_b >= static_cast<int>(e0_r) + e0_g + e0_b,
          "blue-contraction invariant s1 >= s0 preserved");

    const uint64_t weights_lsb = reverse_bits_u64(hi & 0xFFFFFFFFFFFF0000ULL);
    CHECK(weights_lsb != 0ULL, "opposing-channel block must produce non-zero weights");

    int zero_count = 0;
    int max_count = 0;
    for (int i = 0; i < 16; ++i) {
        const uint32_t w = static_cast<uint32_t>((weights_lsb >> (i * 3)) & 7ULL);
        if (w == 0) ++zero_count;
        if (w == 7) ++max_count;
    }
    CHECK(zero_count == 8 && max_count == 8, "half of pixels should map to weight 0 and half to weight 7");
}

void test_opposing_channel_alpha_block() {
    uint8_t block[64];
    for (int i = 0; i < 16; ++i) {
        uint8_t* p = block + i * 4;
        if ((i & 1) == 0) {
            p[0] = 200;
            p[1] = 55;
            p[2] = 128;
            p[3] = 220;
        } else {
            p[0] = 55;
            p[1] = 200;
            p[2] = 128;
            p[3] = 40;
        }
    }

    uint8_t out[16] = {};
    CHECK(
        linkpoint::texcomp::compress_level_rgba(
            block, 4, 4, linkpoint::texcomp::Format::kAstc4x4, out, sizeof(out)),
        "compress_level_rgba succeeded for opposing-channel alpha block");

    const uint64_t lo = load_le64(out);
    const uint64_t hi = load_le64(out + 8);
    CHECK((lo & 0x7FFULL) == 0x042ULL, "expected alpha ASTC block mode 0x042");
    CHECK(((lo >> 13) & 0xFULL) == 12ULL, "expected CEM 12");

    const uint8_t e0_r = static_cast<uint8_t>((lo >> 17) & 0xFFULL);
    const uint8_t e1_r = static_cast<uint8_t>((lo >> 25) & 0xFFULL);
    const uint8_t e0_a = static_cast<uint8_t>((hi >> 1) & 0xFFULL);
    const uint8_t e1_a = static_cast<uint8_t>((hi >> 9) & 0xFFULL);
    CHECK(e0_r != e1_r && e0_a != e1_a, "alpha opposing-channel block must produce distinct RGBA endpoints");

    const uint64_t weights_lsb = reverse_bits_u64(hi & 0xFFFFFFFF00000000ULL);
    CHECK(weights_lsb != 0ULL, "alpha opposing-channel block must produce non-zero weights");
}

void test_uniform_void_extent_fast_path() {
    uint8_t block[64];
    for (int i = 0; i < 16; ++i) {
        block[i * 4 + 0] = 42;
        block[i * 4 + 1] = 128;
        block[i * 4 + 2] = 200;
        block[i * 4 + 3] = 255;
    }

    uint8_t out[16] = {};
    CHECK(
        linkpoint::texcomp::compress_level_rgba(
            block, 4, 4, linkpoint::texcomp::Format::kAstc4x4, out, sizeof(out)),
        "compress_level_rgba succeeded for uniform block");

    CHECK(out[0] == 0xFC && out[1] == 0xFD, "uniform block must use void-extent fast path");
    CHECK(out[8] == 42 && out[10] == 128 && out[12] == 200 && out[14] == 255,
          "void-extent block must preserve exact RGBA color");
}

void test_srgb_checkerboard_downsample() {
    // 4x4 opaque 0/255 sRGB checkerboard (alpha = 255 everywhere) -> linear-light avg ~188.
    uint8_t src[4 * 4 * 4];
    for (int y = 0; y < 4; ++y) {
        for (int x = 0; x < 4; ++x) {
            const uint8_t v = ((x + y) & 1) == 0 ? 0 : 255;
            uint8_t* p = src + (y * 4 + x) * 4;
            p[0] = v;
            p[1] = v;
            p[2] = v;
            p[3] = 255;
        }
    }
    uint8_t dst[2 * 2 * 4] = {};
    linkpoint::texcomp::downsample_rgba_2x2(src, 4, 4, dst, linkpoint::texcomp::Usage::kSrgbColor);

    for (int i = 0; i < 4; ++i) {
        const uint8_t* p = dst + i * 4;
        CHECK(std::abs(static_cast<int>(p[0]) - 188) <= 1, "sRGB mip 1 R must be 188 (+/- 1)");
        CHECK(std::abs(static_cast<int>(p[1]) - 188) <= 1, "sRGB mip 1 G must be 188 (+/- 1)");
        CHECK(std::abs(static_cast<int>(p[2]) - 188) <= 1, "sRGB mip 1 B must be 188 (+/- 1)");
        CHECK(p[3] == 255, "opaque sRGB mip 1 alpha must remain 255");
    }

    // Verify linear usage keeps linear box average (128) for RGBA channels.
    for (int y = 0; y < 4; ++y) {
        for (int x = 0; x < 4; ++x) {
            const uint8_t v = ((x + y) & 1) == 0 ? 0 : 255;
            src[(y * 4 + x) * 4 + 3] = v;
        }
    }
    uint8_t lin_dst[2 * 2 * 4] = {};
    linkpoint::texcomp::downsample_rgba_2x2(src, 4, 4, lin_dst, linkpoint::texcomp::Usage::kLinearData);
    for (int i = 0; i < 4; ++i) {
        const uint8_t* p = lin_dst + i * 4;
        CHECK(std::abs(static_cast<int>(p[0]) - 128) <= 1, "linear mip 1 R must be 128");
        CHECK(std::abs(static_cast<int>(p[1]) - 128) <= 1, "linear mip 1 G must be 128");
        CHECK(std::abs(static_cast<int>(p[2]) - 128) <= 1, "linear mip 1 B must be 128");
        CHECK(std::abs(static_cast<int>(p[3]) - 128) <= 1, "linear mip 1 A must be 128");
    }
}

void test_srgb_alpha_weighted_bleed_prevention_and_zero_alpha_fallback() {
    // 2x2: one opaque green pixel (0, 255, 0, 255) paired with three transparent black pixels (0, 0, 0, 0).
    // Alpha-weighted sRGB filtering must yield pure green (0, 255, 0) with zero dark bleed.
    const uint8_t single_opaque[2 * 2 * 4] = {
        0, 255, 0, 255,
        0,   0, 0,   0,
        0,   0, 0,   0,
        0,   0, 0,   0,
    };
    uint8_t single_dst[4] = {};
    linkpoint::texcomp::downsample_rgba_2x2(
        single_opaque, 2, 2, single_dst, linkpoint::texcomp::Usage::kSrgbColor);
    CHECK(single_dst[0] == 0 && single_dst[1] == 255 && single_dst[2] == 0,
          "opaque green + transparent black must downsample to pure green (0, 255, 0)");
    CHECK(single_dst[3] == 64, "linear alpha average of (255, 0, 0, 0) must be 64");

    // 2x2: two opaque green pixels + two transparent white pixels (255, 255, 255, 0) -> pure green, alpha 128.
    const uint8_t half_opaque[2 * 2 * 4] = {
          0, 255,   0, 255,
        255, 255, 255,   0,
        255, 255, 255,   0,
          0, 255,   0, 255,
    };
    uint8_t half_dst[4] = {};
    linkpoint::texcomp::downsample_rgba_2x2(
        half_opaque, 2, 2, half_dst, linkpoint::texcomp::Usage::kSrgbColor);
    CHECK(half_dst[0] == 0 && half_dst[1] == 255 && half_dst[2] == 0,
          "opaque green + transparent white must downsample to pure green (0, 255, 0)");
    CHECK(half_dst[3] == 128, "linear alpha average of (255, 0, 0, 255) must be 128");

    // 2x2: all four pixels have alpha == 0 -> unweighted linear-light fallback (~188) without division by zero.
    const uint8_t all_zero_alpha[2 * 2 * 4] = {
          0,   0,   0, 0,
        255, 255, 255, 0,
        255, 255, 255, 0,
          0,   0,   0, 0,
    };
    uint8_t zero_dst[4] = {};
    linkpoint::texcomp::downsample_rgba_2x2(
        all_zero_alpha, 2, 2, zero_dst, linkpoint::texcomp::Usage::kSrgbColor);
    CHECK(std::abs(static_cast<int>(zero_dst[0]) - 188) <= 1, "all-zero alpha fallback R must be 188 (+/- 1)");
    CHECK(std::abs(static_cast<int>(zero_dst[1]) - 188) <= 1, "all-zero alpha fallback G must be 188 (+/- 1)");
    CHECK(std::abs(static_cast<int>(zero_dst[2]) - 188) <= 1, "all-zero alpha fallback B must be 188 (+/- 1)");
    CHECK(zero_dst[3] == 0, "all-zero alpha output alpha must be 0");
}

void test_cutout_alpha_coverage_preservation() {
    // 32x32 anti-aliased radial leaf cutout surrounded by transparent black (0, 0, 0, 0).
    // Level 0 has partial coverage; scale_alpha_for_coverage preserves level-0 coverage across
    // mip 1 (16x16) and mip 2 (8x8) within a tight tolerance.
    uint8_t mip0[32 * 32 * 4] = {};
    for (int y = 0; y < 32; ++y) {
        for (int x = 0; x < 32; ++x) {
            const float dx = (static_cast<float>(x) + 0.5f) - 16.0f;
            const float dy = (static_cast<float>(y) + 0.5f) - 16.0f;
            const float dist = std::sqrt(dx * dx + dy * dy);
            // Smooth alpha falloff around radius 11.0 so edge texels span 0..255.
            const float t = (14.0f - dist) / 6.0f;
            const float clamped = t < 0.0f ? 0.0f : (t > 1.0f ? 1.0f : t);
            const uint8_t alpha = static_cast<uint8_t>(std::lround(clamped * 255.0f));
            uint8_t* p = mip0 + (y * 32 + x) * 4;
            if (alpha > 0) {
                p[0] = 0;
                p[1] = 255;
                p[2] = 0;
                p[3] = alpha;
            } else {
                p[0] = 0;
                p[1] = 0;
                p[2] = 0;
                p[3] = 0;
            }
        }
    }

    const float target_cov = linkpoint::texcomp::compute_alpha_coverage(mip0, 32, 32);
    CHECK(target_cov > 0.25f && target_cov < 0.65f, "test fixture must have partial cutout coverage");

    uint8_t mip1[16 * 16 * 4] = {};
    linkpoint::texcomp::downsample_rgba_2x2(
        mip0, 32, 32, mip1, linkpoint::texcomp::Usage::kSrgbColorAlphaMask);
    uint8_t mip1_scaled[16 * 16 * 4];
    std::memcpy(mip1_scaled, mip1, sizeof(mip1));
    linkpoint::texcomp::scale_alpha_for_coverage(mip1_scaled, 16, 16, target_cov);
    const float mip1_cov = linkpoint::texcomp::compute_alpha_coverage(mip1_scaled, 16, 16);
    CHECK(std::fabs(mip1_cov - target_cov) <= 0.05f,
          "mip 1 scaled coverage must match level-0 target coverage within 0.05");

    uint8_t mip2[8 * 8 * 4] = {};
    linkpoint::texcomp::downsample_rgba_2x2(
        mip1, 16, 16, mip2, linkpoint::texcomp::Usage::kSrgbColorAlphaMask);
    uint8_t mip2_scaled[8 * 8 * 4];
    std::memcpy(mip2_scaled, mip2, sizeof(mip2));
    linkpoint::texcomp::scale_alpha_for_coverage(mip2_scaled, 8, 8, target_cov);
    const float mip2_cov = linkpoint::texcomp::compute_alpha_coverage(mip2_scaled, 8, 8);
    CHECK(std::fabs(mip2_cov - target_cov) <= 0.06f,
          "mip 2 scaled coverage must match level-0 target coverage within 0.06");

    // Verify RGB stayed pure green (0, 255, 0) on every non-zero-alpha texel in mip 1.
    for (int i = 0; i < 16 * 16; ++i) {
        if (mip1_scaled[i * 4 + 3] > 0) {
            CHECK(mip1_scaled[i * 4 + 0] == 0 && mip1_scaled[i * 4 + 1] == 255 && mip1_scaled[i * 4 + 2] == 0,
                  "alpha-weighted cutout mip 1 RGB must stay pure green without dark bleed");
        }
    }
}

void test_tangent_normal_downsample_renormalizes_and_preserves_alpha() {
    // 4x4 alternating +/-45 degree tangent normals around Y:
    // +45 deg: (sin 45, 0, cos 45) = (0.7071, 0, 0.7071) -> (218, 128, 218)
    // -45 deg: (-0.7071, 0, 0.7071) -> (37, 128, 218)
    // Alpha alternates 60 / 180 -> linear average 120.
    uint8_t src[4 * 4 * 4];
    for (int y = 0; y < 4; ++y) {
        for (int x = 0; x < 4; ++x) {
            const bool pos = ((x + y) & 1) == 0;
            uint8_t* p = src + (y * 4 + x) * 4;
            p[0] = pos ? 218 : 37;
            p[1] = 128;
            p[2] = 218;
            p[3] = pos ? 60 : 180;
        }
    }
    uint8_t dst[2 * 2 * 4] = {};
    linkpoint::texcomp::downsample_rgba_2x2(src, 4, 4, dst, linkpoint::texcomp::Usage::kTangentNormal);

    for (int i = 0; i < 4; ++i) {
        const uint8_t* p = dst + i * 4;
        const float nx = static_cast<float>(p[0]) * (2.0f / 255.0f) - 1.0f;
        const float ny = static_cast<float>(p[1]) * (2.0f / 255.0f) - 1.0f;
        const float nz = static_cast<float>(p[2]) * (2.0f / 255.0f) - 1.0f;
        const float len = std::sqrt(nx * nx + ny * ny + nz * nz);
        CHECK(std::fabs(len - 1.0f) <= 0.02f, "tangent normal mip 1 must retain unit length (+/- 0.02)");
        CHECK(nz > 0.98f, "averaged +/-45 deg normal must point along +Z");
        CHECK(std::abs(static_cast<int>(p[3]) - 120) <= 1, "tangent normal alpha glossiness must average linearly");
    }

    // Degenerate opposing normals summing to zero must fall back to (0, 0, 1) -> (128, 128, 255).
    uint8_t cancel_src[2 * 2 * 4] = {
        255, 128, 128, 200,  // (+1, 0, 0)
          0, 128, 128, 200,  // (-1, 0, 0)
        255, 128, 128, 200,  // (+1, 0, 0)
          0, 128, 128, 200,  // (-1, 0, 0)
    };
    uint8_t cancel_dst[4] = {};
    linkpoint::texcomp::downsample_rgba_2x2(cancel_src, 2, 2, cancel_dst, linkpoint::texcomp::Usage::kTangentNormal);
    CHECK(cancel_dst[0] == 128 && cancel_dst[1] == 128 && cancel_dst[2] == 255,
          "zero-length normal fallback must produce (0, 0, 1)");
    CHECK(cancel_dst[3] == 200, "zero-length normal fallback must preserve alpha");
}

void test_rg8_and_rgba8_level_packing() {
    uint8_t src[2 * 2 * 4] = {
        10, 20, 30, 40,
        50, 60, 70, 80,
        90, 100, 110, 120,
        130, 140, 150, 160,
    };
    CHECK(linkpoint::texcomp::compressed_level_bytes(2, 2, linkpoint::texcomp::Format::kRg8) == 8,
          "RG8 2x2 must be 8 bytes");
    CHECK(linkpoint::texcomp::compressed_level_bytes(2, 2, linkpoint::texcomp::Format::kRgba8) == 16,
          "RGBA8 2x2 must be 16 bytes");

    uint8_t rg_out[8] = {};
    CHECK(linkpoint::texcomp::compress_level_rgba(src, 2, 2, linkpoint::texcomp::Format::kRg8, rg_out, sizeof(rg_out)),
          "RG8 pack succeeded");
    CHECK(rg_out[0] == 10 && rg_out[1] == 20 && rg_out[2] == 50 && rg_out[3] == 60 &&
              rg_out[4] == 90 && rg_out[5] == 100 && rg_out[6] == 130 && rg_out[7] == 140,
          "RG8 pack preserves R and G channels");

    uint8_t rgba_out[16] = {};
    CHECK(linkpoint::texcomp::compress_level_rgba(src, 2, 2, linkpoint::texcomp::Format::kRgba8, rgba_out, sizeof(rgba_out)),
          "RGBA8 pack succeeded");
    CHECK(std::memcmp(src, rgba_out, sizeof(src)) == 0, "RGBA8 pack preserves all 4 channels");
}

void test_overflow_and_boundary_dimensions() {
    using linkpoint::texcomp::Format;
    using linkpoint::texcomp::compress_level_rgba;
    using linkpoint::texcomp::compressed_level_bytes;

    const Format all_formats[] = {
        Format::kRgba8,
        Format::kAstc4x4,
        Format::kEtc2EacRgba8,
        Format::kEtc2Rgb8,
        Format::kRg8,
        Format::kAstc6x6,
        Format::kAstc8x8,
        Format::kEacRg11,
    };

    const int32_t kInt32Min = std::numeric_limits<int32_t>::min();
    const int32_t kInt32Max = std::numeric_limits<int32_t>::max();
    constexpr uint64_t kMaxSizeT = static_cast<uint64_t>(std::numeric_limits<size_t>::max());

    uint8_t dummy_in[64] = {};
    uint8_t dummy_out[64] = {};

    // Non-positive dimensions must return 0 bytes and fail compression.
    const int32_t invalid_dims[][2] = {
        {0, 0},
        {0, 4},
        {4, 0},
        {-1, 4},
        {4, -1},
        {-16, -16},
        {kInt32Min, 4},
        {4, kInt32Min},
    };
    for (const auto& dims : invalid_dims) {
        for (Format fmt : all_formats) {
            CHECK(compressed_level_bytes(dims[0], dims[1], fmt) == 0,
                  "non-positive dimensions must return 0 compressed_level_bytes");
            CHECK(!compress_level_rgba(dummy_in, dims[0], dims[1], fmt, dummy_out, sizeof(dummy_out)),
                  "non-positive dimensions must fail compress_level_rgba");
        }
    }

    // 65536 x 65536 overflows 32-bit size_t for RGBA8, RG8, ASTC 4x4, and ETC2 EAC RGBA8.
    const uint64_t expected_64k_rgba8 = 65536ULL * 65536ULL * 4ULL;
    const uint64_t expected_64k_rg8 = 65536ULL * 65536ULL * 2ULL;
    const uint64_t expected_64k_block16 = 16384ULL * 16384ULL * 16ULL;
    const uint64_t expected_64k_block8 = 16384ULL * 16384ULL * 8ULL;

    CHECK(compressed_level_bytes(65536, 65536, Format::kRgba8) ==
              (expected_64k_rgba8 > kMaxSizeT ? 0 : static_cast<size_t>(expected_64k_rgba8)),
          "65536x65536 RGBA8 byte size must be exact or 0 on overflow");
    CHECK(compressed_level_bytes(65536, 65536, Format::kRg8) ==
              (expected_64k_rg8 > kMaxSizeT ? 0 : static_cast<size_t>(expected_64k_rg8)),
          "65536x65536 RG8 byte size must be exact or 0 on overflow");
    CHECK(compressed_level_bytes(65536, 65536, Format::kAstc4x4) ==
              (expected_64k_block16 > kMaxSizeT ? 0 : static_cast<size_t>(expected_64k_block16)),
          "65536x65536 ASTC 4x4 byte size must be exact or 0 on overflow");
    CHECK(compressed_level_bytes(65536, 65536, Format::kEtc2EacRgba8) ==
              (expected_64k_block16 > kMaxSizeT ? 0 : static_cast<size_t>(expected_64k_block16)),
          "65536x65536 ETC2 EAC RGBA8 byte size must be exact or 0 on overflow");
    CHECK(compressed_level_bytes(65536, 65536, Format::kEtc2Rgb8) ==
              (expected_64k_block8 > kMaxSizeT ? 0 : static_cast<size_t>(expected_64k_block8)),
          "65536x65536 ETC2 RGB8 byte size must be exact or 0 on overflow");

    // INT32_MAX dimensions must not trigger signed overflow in (w + 3) / 4 or byte math.
    const uint64_t max_blocks = (static_cast<uint64_t>(kInt32Max) - 1ULL) / 4ULL + 1ULL;
    const uint64_t expected_max_row_rgba8 = static_cast<uint64_t>(kInt32Max) * 4ULL;
    const uint64_t expected_max_row_rg8 = static_cast<uint64_t>(kInt32Max) * 2ULL;
    const uint64_t expected_max_row_block16 = max_blocks * 16ULL;
    const uint64_t expected_max_row_block8 = max_blocks * 8ULL;

    CHECK(compressed_level_bytes(kInt32Max, 1, Format::kRgba8) ==
              (expected_max_row_rgba8 > kMaxSizeT ? 0 : static_cast<size_t>(expected_max_row_rgba8)),
          "INT32_MAX x 1 RGBA8 byte size must be overflow-safe");
    CHECK(compressed_level_bytes(kInt32Max, 1, Format::kRg8) ==
              (expected_max_row_rg8 > kMaxSizeT ? 0 : static_cast<size_t>(expected_max_row_rg8)),
          "INT32_MAX x 1 RG8 byte size must be overflow-safe");
    CHECK(compressed_level_bytes(kInt32Max, 1, Format::kAstc4x4) ==
              (expected_max_row_block16 > kMaxSizeT ? 0 : static_cast<size_t>(expected_max_row_block16)),
          "INT32_MAX x 1 ASTC 4x4 byte size must be overflow-safe");
    CHECK(compressed_level_bytes(1, kInt32Max, Format::kEtc2Rgb8) ==
              (expected_max_row_block8 > kMaxSizeT ? 0 : static_cast<size_t>(expected_max_row_block8)),
          "1 x INT32_MAX ETC2 RGB8 byte size must be overflow-safe");

    const uint64_t expected_max_sq_block16 = max_blocks * max_blocks * 16ULL;
    CHECK(compressed_level_bytes(kInt32Max, kInt32Max, Format::kAstc4x4) ==
              (expected_max_sq_block16 > kMaxSizeT ? 0 : static_cast<size_t>(expected_max_sq_block16)),
          "INT32_MAX x INT32_MAX ASTC 4x4 byte size must be overflow-safe");

    // compress_level_rgba must reject overflowing/undersized outputs cleanly.
    const int32_t huge_dims[][2] = {
        {65536, 65536},
        {kInt32Max, 1},
        {1, kInt32Max},
        {kInt32Max, kInt32Max},
    };
    for (const auto& dims : huge_dims) {
        for (Format fmt : all_formats) {
            CHECK(!compress_level_rgba(dummy_in, dims[0], dims[1], fmt, dummy_out, sizeof(dummy_out)),
                  "huge dimensions with small output buffer must fail compress_level_rgba");
        }
    }
}

// Reference Khronos ASTC 2D LDR decoder for the modes emitted by linkpoint_texcomp
// (Void-Extent 0x1FC, 5x5 2-bit opaque 0x0E2 + CEM 8, 4x4 2-bit alpha 0x042 + CEM 12)
// implementing exact Khronos Section C.2.18 weight infill.
void decode_astc_nxn_ref(const uint8_t in[16], int bw, int bh, uint8_t* out_rgba) {
    const uint64_t lo = load_le64(in);
    const uint64_t hi = load_le64(in + 8);
    const uint32_t mode = static_cast<uint32_t>(lo & 0x7FFULL);
    if ((mode & 0x1FFU) == 0x1FCU) {
        for (int i = 0; i < bw * bh; ++i) {
            out_rgba[i * 4 + 0] = in[8];
            out_rgba[i * 4 + 1] = in[10];
            out_rgba[i * 4 + 2] = in[12];
            out_rgba[i * 4 + 3] = in[14];
        }
        return;
    }

    const uint32_t cem = static_cast<uint32_t>((lo >> 13) & 0xFULL);
    const int gw = (mode == 0x0E2U) ? 5 : 4;
    const int gh = (mode == 0x0E2U) ? 5 : 4;
    const uint8_t e0[4] = {
        static_cast<uint8_t>((lo >> 17) & 0xFFULL),
        static_cast<uint8_t>((lo >> 33) & 0xFFULL),
        static_cast<uint8_t>((lo >> 49) & 0xFFULL),
        (cem == 12U) ? static_cast<uint8_t>((hi >> 1) & 0xFFULL) : static_cast<uint8_t>(255),
    };
    const uint8_t e1[4] = {
        static_cast<uint8_t>((lo >> 25) & 0xFFULL),
        static_cast<uint8_t>((lo >> 41) & 0xFFULL),
        static_cast<uint8_t>(((lo >> 57) & 0x7FULL) | ((hi & 1ULL) << 7)),
        (cem == 12U) ? static_cast<uint8_t>((hi >> 9) & 0xFFULL) : static_cast<uint8_t>(255),
    };

    const uint64_t weight_mask = (gw == 5) ? 0xFFFFFFFFFFFFC000ULL : 0xFFFFFFFF00000000ULL;
    const uint64_t weights_lsb = reverse_bits_u64(hi & weight_mask);
    static constexpr int kUnquant2Bit[4] = {0, 21, 43, 64};
    int grid[25] = {};
    for (int i = 0; i < gw * gh; ++i) {
        const uint32_t q = static_cast<uint32_t>((weights_lsb >> (i * 2)) & 3ULL);
        grid[i] = kUnquant2Bit[q];
    }

    const int ds = (1024 + (bw / 2)) / (bw - 1);
    const int dt = (1024 + (bh / 2)) / (bh - 1);
    for (int t = 0; t < bh; ++t) {
        const int ct = dt * t;
        const int gt = (ct * (gh - 1) + 32) >> 6;
        const int jt = gt >> 4;
        const int ft = gt & 0xF;
        for (int s = 0; s < bw; ++s) {
            const int cs = ds * s;
            const int gs = (cs * (gw - 1) + 32) >> 6;
            const int js = gs >> 4;
            const int fs = gs & 0xF;
            const int v0 = js + jt * gw;
            const int w11 = (fs * ft + 8) >> 4;
            const int w10 = ft - w11;
            const int w01 = fs - w11;
            const int w00 = 16 - fs - ft + w11;
            const int p00 = grid[v0];
            const int p01 = (js + 1 < gw) ? grid[v0 + 1] : 0;
            const int p10 = (jt + 1 < gh) ? grid[v0 + gw] : 0;
            const int p11 = (js + 1 < gw && jt + 1 < gh) ? grid[v0 + gw + 1] : 0;
            const int w = (p00 * w00 + p01 * w01 + p10 * w10 + p11 * w11 + 8) >> 4;
            uint8_t* dst = out_rgba + (t * bw + s) * 4;
            for (int c = 0; c < 4; ++c) {
                dst[c] = static_cast<uint8_t>((static_cast<int>(e0[c]) * (64 - w) + static_cast<int>(e1[c]) * w + 32) >> 6);
            }
        }
    }
}

void test_astc_6x6_and_8x8_byte_sizes_pot_and_npot() {
    using linkpoint::texcomp::Format;
    using linkpoint::texcomp::compressed_level_bytes;

    // Power-of-two levels
    CHECK(compressed_level_bytes(1024, 1024, Format::kAstc6x6) == 171ULL * 171ULL * 16ULL, "1024x1024 ASTC 6x6 bytes");
    CHECK(compressed_level_bytes(1024, 1024, Format::kAstc8x8) == 128ULL * 128ULL * 16ULL, "1024x1024 ASTC 8x8 bytes");
    CHECK(compressed_level_bytes(512, 512, Format::kAstc6x6) == 86ULL * 86ULL * 16ULL, "512x512 ASTC 6x6 bytes");
    CHECK(compressed_level_bytes(512, 512, Format::kAstc8x8) == 64ULL * 64ULL * 16ULL, "512x512 ASTC 8x8 bytes");
    CHECK(compressed_level_bytes(8, 8, Format::kAstc6x6) == 2ULL * 2ULL * 16ULL, "8x8 ASTC 6x6 bytes");
    CHECK(compressed_level_bytes(8, 8, Format::kAstc8x8) == 16ULL, "8x8 ASTC 8x8 bytes");
    CHECK(compressed_level_bytes(4, 4, Format::kAstc6x6) == 16ULL, "4x4 ASTC 6x6 bytes");
    CHECK(compressed_level_bytes(4, 4, Format::kAstc8x8) == 16ULL, "4x4 ASTC 8x8 bytes");
    CHECK(compressed_level_bytes(1, 1, Format::kAstc6x6) == 16ULL, "1x1 ASTC 6x6 bytes");
    CHECK(compressed_level_bytes(1, 1, Format::kAstc8x8) == 16ULL, "1x1 ASTC 8x8 bytes");

    // Non-power-of-two levels
    CHECK(compressed_level_bytes(100, 50, Format::kAstc6x6) == 17ULL * 9ULL * 16ULL, "100x50 ASTC 6x6 bytes");
    CHECK(compressed_level_bytes(100, 50, Format::kAstc8x8) == 13ULL * 7ULL * 16ULL, "100x50 ASTC 8x8 bytes");
    CHECK(compressed_level_bytes(6, 6, Format::kAstc6x6) == 16ULL, "6x6 ASTC 6x6 bytes");
    CHECK(compressed_level_bytes(7, 5, Format::kAstc6x6) == 2ULL * 1ULL * 16ULL, "7x5 ASTC 6x6 bytes");
    CHECK(compressed_level_bytes(13, 7, Format::kAstc8x8) == 2ULL * 1ULL * 16ULL, "13x7 ASTC 8x8 bytes");
}

void test_astc_6x6_and_8x8_blocks_and_reconstruction() {
    using linkpoint::texcomp::Format;
    using linkpoint::texcomp::compress_level_rgba;

    const struct {
        Format format;
        int bw;
        int bh;
    } cases[] = {
        {Format::kAstc6x6, 6, 6},
        {Format::kAstc8x8, 8, 8},
    };

    for (const auto& c : cases) {
        const int pixels = c.bw * c.bh;

        // 1. Uniform block -> lossless void-extent.
        uint8_t uniform_in[8 * 8 * 4];
        for (int i = 0; i < pixels; ++i) {
            uniform_in[i * 4 + 0] = 33;
            uniform_in[i * 4 + 1] = 144;
            uniform_in[i * 4 + 2] = 211;
            uniform_in[i * 4 + 3] = 255;
        }
        uint8_t out[16] = {};
        CHECK(compress_level_rgba(uniform_in, c.bw, c.bh, c.format, out, sizeof(out)),
              "uniform ASTC 6x6/8x8 compression succeeded");
        CHECK(out[0] == 0xFC && out[1] == 0xFD, "uniform ASTC 6x6/8x8 uses void-extent");
        uint8_t decoded[8 * 8 * 4] = {};
        decode_astc_nxn_ref(out, c.bw, c.bh, decoded);
        CHECK(std::memcmp(uniform_in, decoded, static_cast<size_t>(pixels) * 4) == 0,
              "uniform ASTC 6x6/8x8 decodes losslessly");

        // 2. Opaque smooth gradient -> mode 0x0E2 (5x5 2-bit weights), CEM 8, accurate reconstruction.
        uint8_t grad_in[8 * 8 * 4];
        for (int y = 0; y < c.bh; ++y) {
            for (int x = 0; x < c.bw; ++x) {
                uint8_t* p = grad_in + (y * c.bw + x) * 4;
                p[0] = static_cast<uint8_t>(20 + (x * 200) / (c.bw - 1));
                p[1] = static_cast<uint8_t>(220 - (x * 180) / (c.bw - 1));
                p[2] = 100;
                p[3] = 255;
            }
        }
        std::memset(out, 0, sizeof(out));
        CHECK(compress_level_rgba(grad_in, c.bw, c.bh, c.format, out, sizeof(out)),
              "opaque gradient ASTC 6x6/8x8 compression succeeded");
        const uint64_t lo_op = load_le64(out);
        const uint64_t hi_op = load_le64(out + 8);
        CHECK((lo_op & 0x7FFULL) == 0x0E2ULL, "expected opaque ASTC 6x6/8x8 block mode 0x0E2 (5x5 2-bit)");
        CHECK(((lo_op >> 13) & 0xFULL) == 8ULL, "expected CEM 8 for opaque ASTC 6x6/8x8");
        const uint8_t e0_r = static_cast<uint8_t>((lo_op >> 17) & 0xFFULL);
        const uint8_t e1_r = static_cast<uint8_t>((lo_op >> 25) & 0xFFULL);
        const uint8_t e0_g = static_cast<uint8_t>((lo_op >> 33) & 0xFFULL);
        const uint8_t e1_g = static_cast<uint8_t>((lo_op >> 41) & 0xFFULL);
        const uint8_t e0_b = static_cast<uint8_t>((lo_op >> 49) & 0xFFULL);
        const uint8_t e1_b = static_cast<uint8_t>(((lo_op >> 57) & 0x7FULL) | ((hi_op & 1ULL) << 7));
        CHECK(static_cast<int>(e1_r) + e1_g + e1_b >= static_cast<int>(e0_r) + e0_g + e0_b,
              "blue-contraction invariant s1 >= s0 preserved for ASTC 6x6/8x8");

        decode_astc_nxn_ref(out, c.bw, c.bh, decoded);
        double sq_err = 0.0;
        for (int i = 0; i < pixels; ++i) {
            for (int ch = 0; ch < 3; ++ch) {
                const double d = static_cast<double>(grad_in[i * 4 + ch]) - static_cast<double>(decoded[i * 4 + ch]);
                sq_err += d * d;
            }
            CHECK(decoded[i * 4 + 3] == 255, "opaque ASTC 6x6/8x8 decodes alpha=255");
        }
        const double rmse = std::sqrt(sq_err / static_cast<double>(pixels * 3));
        CHECK(rmse < 20.0, "opaque ASTC 6x6/8x8 gradient reconstruction RMSE must be low");

        // 3. Alpha block -> mode 0x042 (4x4 2-bit weights), CEM 12, preserves alpha gradient.
        uint8_t alpha_in[8 * 8 * 4];
        for (int y = 0; y < c.bh; ++y) {
            for (int x = 0; x < c.bw; ++x) {
                uint8_t* p = alpha_in + (y * c.bw + x) * 4;
                const bool hi_half = (x >= c.bw / 2);
                p[0] = hi_half ? 210 : 40;
                p[1] = hi_half ? 60 : 190;
                p[2] = 128;
                p[3] = hi_half ? 230 : 30;
            }
        }
        std::memset(out, 0, sizeof(out));
        CHECK(compress_level_rgba(alpha_in, c.bw, c.bh, c.format, out, sizeof(out)),
              "alpha ASTC 6x6/8x8 compression succeeded");
        const uint64_t lo_al = load_le64(out);
        const uint64_t hi_al = load_le64(out + 8);
        CHECK((lo_al & 0x7FFULL) == 0x042ULL, "expected alpha ASTC 6x6/8x8 block mode 0x042 (4x4 2-bit)");
        CHECK(((lo_al >> 13) & 0xFULL) == 12ULL, "expected CEM 12 for alpha ASTC 6x6/8x8");
        const uint8_t e0_a = static_cast<uint8_t>((hi_al >> 1) & 0xFFULL);
        const uint8_t e1_a = static_cast<uint8_t>((hi_al >> 9) & 0xFFULL);
        CHECK(e0_a != e1_a, "alpha ASTC 6x6/8x8 must preserve distinct alpha endpoints");

        // 4. NPOT multi-block image (13x7) succeeds with exact byte length.
        uint8_t npot_in[13 * 7 * 4];
        for (int i = 0; i < 13 * 7; ++i) {
            npot_in[i * 4 + 0] = static_cast<uint8_t>((i * 7) & 0xFF);
            npot_in[i * 4 + 1] = static_cast<uint8_t>((i * 13) & 0xFF);
            npot_in[i * 4 + 2] = static_cast<uint8_t>((i * 3) & 0xFF);
            npot_in[i * 4 + 3] = 255;
        }
        const size_t npot_bytes = linkpoint::texcomp::compressed_level_bytes(13, 7, c.format);
        uint8_t npot_out[16 * 6] = {};
        CHECK(npot_bytes <= sizeof(npot_out), "npot buffer large enough");
        CHECK(compress_level_rgba(npot_in, 13, 7, c.format, npot_out, npot_bytes),
              "NPOT 13x7 ASTC 6x6/8x8 compression succeeded");
        CHECK(!compress_level_rgba(npot_in, 13, 7, c.format, npot_out, npot_bytes - 1),
              "NPOT 13x7 ASTC 6x6/8x8 rejects undersized output buffer");
    }
}

// Reference Khronos OpenGL ES 3.0 EAC_R11 unsigned 11-bit decoder (Section C.2.1).
void decode_eac_r11_ref(const uint8_t in[8], uint8_t out_r8[16]) {
    static constexpr int32_t kEacFullTables[16][8] = {
        {-3, -6, -9, -15, 2, 5, 8, 14},
        {-3, -7, -10, -13, 2, 6, 9, 12},
        {-2, -5, -8, -13, 1, 4, 7, 12},
        {-2, -4, -6, -13, 1, 3, 5, 12},
        {-3, -6, -8, -12, 2, 5, 7, 11},
        {-3, -7, -9, -11, 2, 6, 8, 10},
        {-4, -7, -8, -11, 3, 6, 7, 10},
        {-3, -5, -8, -11, 2, 4, 7, 10},
        {-2, -6, -8, -10, 1, 5, 7, 9},
        {-2, -5, -8, -10, 1, 4, 7, 9},
        {-2, -4, -8, -10, 1, 3, 7, 9},
        {-2, -5, -7, -10, 1, 4, 6, 9},
        {-3, -4, -7, -10, 2, 3, 6, 9},
        {-1, -2, -3, -10, 0, 1, 2, 9},
        {-4, -6, -8, -9, 3, 5, 7, 8},
        {-3, -5, -7, -9, 2, 4, 6, 8},
    };
    uint64_t word = 0;
    for (int i = 0; i < 8; ++i) {
        word = (word << 8) | static_cast<uint64_t>(in[i]);
    }
    const int32_t base = static_cast<int32_t>((word >> 56) & 0xFFULL);
    const int32_t mult = static_cast<int32_t>((word >> 52) & 0xFULL);
    const int32_t table = static_cast<int32_t>((word >> 48) & 0xFULL);
    for (int i = 0; i < 16; ++i) {
        const int32_t idx = static_cast<int32_t>((word >> (45 - i * 3)) & 7ULL);
        const int32_t mod = kEacFullTables[table][idx];
        int32_t val11 = (mult == 0) ? (base * 8 + 4 + mod) : (base * 8 + 4 + mod * mult * 8);
        if (val11 < 0) val11 = 0;
        if (val11 > 2047) val11 = 2047;
        const int x = i / 4;
        const int y = i % 4;
        out_r8[y * 4 + x] = static_cast<uint8_t>(std::lround(static_cast<double>(val11) * 255.0 / 2047.0));
    }
}

void test_eac_rg11_block_sizes_and_reconstruction() {
    using linkpoint::texcomp::Format;
    using linkpoint::texcomp::Usage;
    using linkpoint::texcomp::compress_level_rgba;
    using linkpoint::texcomp::compressed_level_bytes;
    using linkpoint::texcomp::downsample_rgba_2x2;
    using linkpoint::texcomp::mip_level_count;

    // 1. Exact block byte sizes (16 bytes per 4x4 block = 1.0 B/px, 50% of RG8).
    CHECK(compressed_level_bytes(1024, 1024, Format::kEacRg11) == 1048576ULL, "1024x1024 EAC_RG11 must be 1048576 bytes");
    CHECK(compressed_level_bytes(1024, 1024, Format::kEacRg11) * 2ULL == compressed_level_bytes(1024, 1024, Format::kRg8),
          "1024x1024 EAC_RG11 must be 50% of RG8");
    CHECK(compressed_level_bytes(512, 512, Format::kEacRg11) == 262144ULL, "512x512 EAC_RG11 bytes");
    CHECK(compressed_level_bytes(4, 4, Format::kEacRg11) == 16ULL, "4x4 EAC_RG11 bytes");
    CHECK(compressed_level_bytes(1, 1, Format::kEacRg11) == 16ULL, "1x1 EAC_RG11 bytes");
    CHECK(compressed_level_bytes(5, 5, Format::kEacRg11) == 64ULL, "5x5 NPOT EAC_RG11 bytes");
    CHECK(compressed_level_bytes(13, 7, Format::kEacRg11) == 128ULL, "13x7 NPOT EAC_RG11 bytes");

    // 2. Uniform flat normal (128, 128, 255, 255) round-trips accurately.
    uint8_t flat_in[4 * 4 * 4];
    for (int i = 0; i < 16; ++i) {
        flat_in[i * 4 + 0] = 128;
        flat_in[i * 4 + 1] = 128;
        flat_in[i * 4 + 2] = 255;
        flat_in[i * 4 + 3] = 255;
    }
    uint8_t out[16] = {};
    CHECK(compress_level_rgba(flat_in, 4, 4, Format::kEacRg11, out, sizeof(out)),
          "uniform flat normal EAC_RG11 compression succeeded");
    uint8_t dec_r[16] = {};
    uint8_t dec_g[16] = {};
    decode_eac_r11_ref(out, dec_r);
    decode_eac_r11_ref(out + 8, dec_g);
    for (int i = 0; i < 16; ++i) {
        CHECK(std::abs(static_cast<int>(dec_r[i]) - 128) <= 1, "flat normal R decodes to 128 (+/-1)");
        CHECK(std::abs(static_cast<int>(dec_g[i]) - 128) <= 1, "flat normal G decodes to 128 (+/-1)");
    }

    // 3. Orthogonal R and G gradients: verify independent channel reconstruction & zero cross-channel bleed.
    uint8_t grad_in[4 * 4 * 4];
    for (int y = 0; y < 4; ++y) {
        for (int x = 0; x < 4; ++x) {
            uint8_t* p = grad_in + (y * 4 + x) * 4;
            p[0] = static_cast<uint8_t>(64 + x * 42);  // R varies along X only
            p[1] = static_cast<uint8_t>(190 - y * 40); // G varies along Y only
            p[2] = 230;
            p[3] = 255;
        }
    }
    std::memset(out, 0, sizeof(out));
    CHECK(compress_level_rgba(grad_in, 4, 4, Format::kEacRg11, out, sizeof(out)),
          "orthogonal gradient EAC_RG11 compression succeeded");
    decode_eac_r11_ref(out, dec_r);
    decode_eac_r11_ref(out + 8, dec_g);
    double sq_err = 0.0;
    for (int i = 0; i < 16; ++i) {
        const int er = std::abs(static_cast<int>(dec_r[i]) - static_cast<int>(grad_in[i * 4 + 0]));
        const int eg = std::abs(static_cast<int>(dec_g[i]) - static_cast<int>(grad_in[i * 4 + 1]));
        CHECK(er <= 8, "EAC_RG11 R channel error bounded");
        CHECK(eg <= 8, "EAC_RG11 G channel error bounded");
        sq_err += static_cast<double>(er * er + eg * eg);
    }
    const double rmse = std::sqrt(sq_err / 32.0);
    CHECK(rmse < 4.5, "EAC_RG11 orthogonal gradient RMSE must be low");

    // Constant G while R varies sharply -> G must stay exact (no cross-channel quantization bleed).
    uint8_t bleed_in[4 * 4 * 4];
    for (int i = 0; i < 16; ++i) {
        bleed_in[i * 4 + 0] = (i < 8) ? 20 : 235;
        bleed_in[i * 4 + 1] = 128;
        bleed_in[i * 4 + 2] = 200;
        bleed_in[i * 4 + 3] = 255;
    }
    CHECK(compress_level_rgba(bleed_in, 4, 4, Format::kEacRg11, out, sizeof(out)),
          "cross-channel isolation EAC_RG11 compression succeeded");
    decode_eac_r11_ref(out, dec_r);
    decode_eac_r11_ref(out + 8, dec_g);
    for (int i = 0; i < 16; ++i) {
        CHECK(std::abs(static_cast<int>(dec_g[i]) - 128) <= 1, "varying R must not bleed into constant G");
    }

    // 4. Full renormalized mip chain for Usage::kTangentNormal with Format::kEacRg11 (16x16 down to 1x1).
    uint8_t cur[16 * 16 * 4];
    uint8_t next[16 * 16 * 4];
    for (int y = 0; y < 16; ++y) {
        for (int x = 0; x < 16; ++x) {
            const bool pos = ((x + y) & 1) == 0;
            uint8_t* p = cur + (y * 16 + x) * 4;
            p[0] = pos ? 200 : 56;
            p[1] = 128;
            p[2] = 228;
            p[3] = 255;
        }
    }
    int32_t cw = 16;
    int32_t ch = 16;
    const int32_t levels = mip_level_count(cw, ch);
    CHECK(levels == 5, "16x16 mip chain must have 5 levels");
    uint8_t level_buf[16 * 16] = {};
    for (int32_t lvl = 0; lvl < levels; ++lvl) {
        const size_t bytes = compressed_level_bytes(cw, ch, Format::kEacRg11);
        CHECK(bytes > 0 && bytes <= sizeof(level_buf), "EAC_RG11 mip level byte size valid");
        CHECK(compress_level_rgba(cur, cw, ch, Format::kEacRg11, level_buf, bytes),
              "EAC_RG11 mip level compression succeeded");
        // Verify first block decodes to valid tangent-space XY (x^2 + y^2 <= 1.05).
        decode_eac_r11_ref(level_buf, dec_r);
        decode_eac_r11_ref(level_buf + 8, dec_g);
        for (int i = 0; i < 16; ++i) {
            const float nx = static_cast<float>(dec_r[i]) * (2.0f / 255.0f) - 1.0f;
            const float ny = static_cast<float>(dec_g[i]) * (2.0f / 255.0f) - 1.0f;
            CHECK(nx * nx + ny * ny <= 1.05f, "EAC_RG11 decoded normal XY must stay within unit disk");
        }
        if (lvl + 1 < levels) {
            const int32_t nw = cw > 1 ? cw / 2 : 1;
            const int32_t nh = ch > 1 ? ch / 2 : 1;
            downsample_rgba_2x2(cur, cw, ch, next, Usage::kTangentNormal);
            std::memcpy(cur, next, static_cast<size_t>(nw) * static_cast<size_t>(nh) * 4);
            cw = nw;
            ch = nh;
        }
    }
}

}  // namespace

int main() {
    test_opposing_channel_opaque_block();
    test_opposing_channel_alpha_block();
    test_uniform_void_extent_fast_path();
    test_srgb_checkerboard_downsample();
    test_srgb_alpha_weighted_bleed_prevention_and_zero_alpha_fallback();
    test_cutout_alpha_coverage_preservation();
    test_tangent_normal_downsample_renormalizes_and_preserves_alpha();
    test_rg8_and_rgba8_level_packing();
    test_overflow_and_boundary_dimensions();
    test_astc_6x6_and_8x8_byte_sizes_pot_and_npot();
    test_astc_6x6_and_8x8_blocks_and_reconstruction();
    test_eac_rg11_block_sizes_and_reconstruction();
    std::printf("All linkpoint_texcomp tests passed!\n");
    return 0;
}
