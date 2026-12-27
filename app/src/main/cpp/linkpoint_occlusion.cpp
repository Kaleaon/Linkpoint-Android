#include "linkpoint_occlusion.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>

#if defined(__ARM_NEON) || defined(__aarch64__)
#include <arm_neon.h>
#define LINKPOINT_OCCLUSION_NEON 1
#else
#define LINKPOINT_OCCLUSION_NEON 0
#endif

namespace linkpoint::occlusion {

namespace {

inline constexpr float kNearClipW = 0.05f;
inline constexpr float kDepthBias = 1.0e-5f;
inline constexpr int32_t kMaxClippedVerts = 6;
inline constexpr int32_t kMaxMipLevels = 16;

struct ClipVert {
    float x;
    float y;
    float z;
    float w;
};

struct ScreenVert {
    float x;
    float y;
    float z;
};

// Outward-facing CCW quad indices for unit cube corners indexed by
// bit0 = +axisX, bit1 = +axisY, bit2 = +axisZ.
inline constexpr int32_t kCubeFaces[6][4] = {
    {0, 4, 6, 2},  // -X
    {1, 3, 7, 5},  // +X
    {0, 1, 5, 4},  // -Y
    {2, 6, 7, 3},  // +Y
    {0, 2, 3, 1},  // -Z
    {4, 5, 7, 6},  // +Z
};

bool is_power_of_two(int32_t v) {
    return v > 0 && (v & (v - 1)) == 0;
}

int32_t compute_mip_offsets(
    int32_t width,
    int32_t height,
    int32_t* out_offsets,
    int32_t* out_widths,
    int32_t* out_heights) {
    int32_t levels = 0;
    int32_t offset = 0;
    int32_t w = width;
    int32_t h = height;
    while (levels < kMaxMipLevels) {
        out_offsets[levels] = offset;
        out_widths[levels] = w;
        out_heights[levels] = h;
        offset += w * h;
        levels++;
        if (w == 1 && h == 1) break;
        w = (w > 1) ? (w >> 1) : 1;
        h = (h > 1) ? (h >> 1) : 1;
    }
    return levels;
}

inline ClipVert transform_point(const float* m, float px, float py, float pz) {
    return ClipVert{
        m[0] * px + m[4] * py + m[8] * pz + m[12],
        m[1] * px + m[5] * py + m[9] * pz + m[13],
        m[2] * px + m[6] * py + m[10] * pz + m[14],
        m[3] * px + m[7] * py + m[11] * pz + m[15],
    };
}

// Sutherland-Hodgman clip of a convex polygon against w >= kNearClipW.
int32_t clip_poly_near_w(const ClipVert* in_verts, int32_t in_count, ClipVert* out_verts) {
    int32_t out_count = 0;
    ClipVert prev = in_verts[in_count - 1];
    float prev_d = prev.w - kNearClipW;
    bool prev_in = prev_d >= 0.0f;

    for (int32_t i = 0; i < in_count; ++i) {
        const ClipVert curr = in_verts[i];
        const float curr_d = curr.w - kNearClipW;
        const bool curr_in = curr_d >= 0.0f;

        if (curr_in != prev_in) {
            const float denom = prev_d - curr_d;
            const float t = (std::fabs(denom) > 1e-12f) ? (prev_d / denom) : 0.0f;
            if (out_count < kMaxClippedVerts) {
                out_verts[out_count++] = ClipVert{
                    prev.x + (curr.x - prev.x) * t,
                    prev.y + (curr.y - prev.y) * t,
                    prev.z + (curr.z - prev.z) * t,
                    prev.w + (curr.w - prev.w) * t,
                };
            }
        }
        if (curr_in && out_count < kMaxClippedVerts) {
            out_verts[out_count++] = curr;
        }
        prev = curr;
        prev_d = curr_d;
        prev_in = curr_in;
    }
    return out_count;
}

// Rasterize a front-facing convex screen-space polygon using inner-conservative pixel coverage
// and conservative per-pixel max depth.
void rasterize_convex_poly_conservative(
    const ScreenVert* verts,
    int32_t count,
    int32_t width,
    int32_t height,
    float* depth_buf) {
    if (count < 3) return;

    // Verify front-facing winding in top-down screen space (negative 2D signed area)
    // and select a non-degenerate triangle for the exact affine depth plane z(x, y).
    float best_area2 = 0.0f;
    int32_t best_i = 1;
    int32_t best_j = 2;
    float signed_area2 = 0.0f;
    const ScreenVert& v0 = verts[0];
    for (int32_t i = 1; i + 1 < count; ++i) {
        const float ax = verts[i].x - v0.x;
        const float ay = verts[i].y - v0.y;
        const float bx = verts[i + 1].x - v0.x;
        const float by = verts[i + 1].y - v0.y;
        const float tri_area2 = ax * by - ay * bx;
        signed_area2 += tri_area2;
        if (tri_area2 < best_area2) {
            best_area2 = tri_area2;
            best_i = i;
            best_j = i + 1;
        }
    }
    // Backface cull or degenerate sliver.
    if (signed_area2 >= -1e-4f || best_area2 >= -1e-5f) return;

    // Bounding box in integer pixel coordinates.
    float min_xf = verts[0].x;
    float max_xf = verts[0].x;
    float min_yf = verts[0].y;
    float max_yf = verts[0].y;
    for (int32_t i = 1; i < count; ++i) {
        min_xf = std::min(min_xf, verts[i].x);
        max_xf = std::max(max_xf, verts[i].x);
        min_yf = std::min(min_yf, verts[i].y);
        max_yf = std::max(max_yf, verts[i].y);
    }

    const int32_t min_x = std::max(0, static_cast<int32_t>(std::floor(min_xf)));
    const int32_t max_x = std::min(width - 1, static_cast<int32_t>(std::ceil(max_xf)) - 1);
    const int32_t min_y = std::max(0, static_cast<int32_t>(std::floor(min_yf)));
    const int32_t max_y = std::min(height - 1, static_cast<int32_t>(std::ceil(max_yf)) - 1);
    if (min_x > max_x || min_y > max_y) return;

    // Compute affine depth plane z(x, y) = z_origin + dz_dx * x + dz_dy * y from (v0, v_i, v_j).
    const ScreenVert& va = verts[best_i];
    const ScreenVert& vb = verts[best_j];
    const float inv_area = 1.0f / best_area2;
    const float dz_a = va.z - v0.z;
    const float dz_b = vb.z - v0.z;
    const float dx_a = va.x - v0.x;
    const float dy_a = va.y - v0.y;
    const float dx_b = vb.x - v0.x;
    const float dy_b = vb.y - v0.y;
    const float dz_dx = (dz_a * dy_b - dz_b * dy_a) * inv_area;
    const float dz_dy = (dx_a * dz_b - dx_b * dz_a) * inv_area;
    // Conservative max depth over the 1x1 pixel square [px, px+1] x [py, py+1].
    const float z_pixel_conserv = 0.5f * (std::fabs(dz_dx) + std::fabs(dz_dy));
    const float z_origin = v0.z - dz_dx * v0.x - dz_dy * v0.y + z_pixel_conserv;

    // Precompute inner-conservative edge equations:
    // E_k(x, y) = A_k * x + B_k * y + C_k >= 0 iff entire 1x1 pixel square is inside edge k.
    float edge_a[kMaxClippedVerts];
    float edge_b[kMaxClippedVerts];
    float edge_c[kMaxClippedVerts];
    int32_t edge_count = 0;
    for (int32_t i = 0; i < count; ++i) {
        const ScreenVert& p0 = verts[i];
        const ScreenVert& p1 = verts[(i + 1) % count];
        const float dx = p1.x - p0.x;
        const float dy = p1.y - p0.y;
        if (dx * dx + dy * dy < 1e-8f) continue;
        const float a = dy;
        const float b = -dx;
        const float c = dx * p0.y - dy * p0.x - 0.5f * (std::fabs(a) + std::fabs(b));
        edge_a[edge_count] = a;
        edge_b[edge_count] = b;
        edge_c[edge_count] = c;
        edge_count++;
    }
    if (edge_count < 3) return;

    const float start_x = static_cast<float>(min_x) + 0.5f;
    const float start_y = static_cast<float>(min_y) + 0.5f;

    float row_e[kMaxClippedVerts];
    for (int32_t e = 0; e < edge_count; ++e) {
        row_e[e] = edge_a[e] * start_x + edge_b[e] * start_y + edge_c[e];
    }
    float row_z = z_origin + dz_dx * start_x + dz_dy * start_y;

#if LINKPOINT_OCCLUSION_NEON
    const float32x4_t lane_offsets = {0.0f, 1.0f, 2.0f, 3.0f};
    const float32x4_t zero_v = vdupq_n_f32(0.0f);
    const float32x4_t one_v = vdupq_n_f32(1.0f);
    const float32x4_t dz_dx4 = vdupq_n_f32(dz_dx * 4.0f);
    const float32x4_t dz_dx_lanes = vmulq_n_f32(lane_offsets, dz_dx);
    float32x4_t edge_a4[kMaxClippedVerts];
    float32x4_t edge_a_lanes[kMaxClippedVerts];
    for (int32_t e = 0; e < edge_count; ++e) {
        edge_a4[e] = vdupq_n_f32(edge_a[e] * 4.0f);
        edge_a_lanes[e] = vmulq_n_f32(lane_offsets, edge_a[e]);
    }
#endif

    for (int32_t py = min_y; py <= max_y; ++py) {
        float* row_ptr = depth_buf + py * width;
        int32_t px = min_x;

#if LINKPOINT_OCCLUSION_NEON
        float32x4_t cur_e[kMaxClippedVerts];
        for (int32_t e = 0; e < edge_count; ++e) {
            cur_e[e] = vaddq_f32(vdupq_n_f32(row_e[e]), edge_a_lanes[e]);
        }
        float32x4_t cur_z = vaddq_f32(vdupq_n_f32(row_z), dz_dx_lanes);

        for (; px + 3 <= max_x; px += 4) {
            uint32x4_t inside = vcgeq_f32(cur_e[0], zero_v);
            for (int32_t e = 1; e < edge_count; ++e) {
                inside = vandq_u32(inside, vcgeq_f32(cur_e[e], zero_v));
            }
            // Fast skip when none of the 4 pixels are inside the polygon.
            const uint64x2_t mask64 = vreinterpretq_u64_u32(inside);
            if ((vgetq_lane_u64(mask64, 0) | vgetq_lane_u64(mask64, 1)) != 0ULL) {
                const float32x4_t clamped_z = vminq_f32(vmaxq_f32(cur_z, zero_v), one_v);
                const float32x4_t old_z = vld1q_f32(row_ptr + px);
                const float32x4_t min_z = vminq_f32(old_z, clamped_z);
                const float32x4_t out_z = vbslq_f32(inside, min_z, old_z);
                vst1q_f32(row_ptr + px, out_z);
            }
            for (int32_t e = 0; e < edge_count; ++e) {
                cur_e[e] = vaddq_f32(cur_e[e], edge_a4[e]);
            }
            cur_z = vaddq_f32(cur_z, dz_dx4);
        }
#endif

        // Scalar tail (or full scanline on non-NEON targets).
        const float dx_step = static_cast<float>(px - min_x);
        float s_e[kMaxClippedVerts];
        for (int32_t e = 0; e < edge_count; ++e) {
            s_e[e] = row_e[e] + edge_a[e] * dx_step;
        }
        float s_z = row_z + dz_dx * dx_step;

        for (; px <= max_x; ++px) {
            bool inside = true;
            for (int32_t e = 0; e < edge_count; ++e) {
                if (s_e[e] < 0.0f) {
                    inside = false;
                    break;
                }
            }
            if (inside) {
                const float clamped_z = std::min(1.0f, std::max(0.0f, s_z));
                if (clamped_z < row_ptr[px]) {
                    row_ptr[px] = clamped_z;
                }
            }
            for (int32_t e = 0; e < edge_count; ++e) {
                s_e[e] += edge_a[e];
            }
            s_z += dz_dx;
        }

        for (int32_t e = 0; e < edge_count; ++e) {
            row_e[e] += edge_b[e];
        }
        row_z += dz_dy;
    }
}

void build_hiz_pyramid(
    int32_t levels,
    const int32_t* offsets,
    const int32_t* widths,
    const int32_t* heights,
    float* hiz) {
    for (int32_t lvl = 1; lvl < levels; ++lvl) {
        const float* src = hiz + offsets[lvl - 1];
        float* dst = hiz + offsets[lvl];
        const int32_t src_w = widths[lvl - 1];
        const int32_t src_h = heights[lvl - 1];
        const int32_t dst_w = widths[lvl];
        const int32_t dst_h = heights[lvl];

        if (src_w >= 2 && src_h >= 2) {
            for (int32_t y = 0; y < dst_h; ++y) {
                const float* row0 = src + (y * 2) * src_w;
                const float* row1 = src + (y * 2 + 1) * src_w;
                float* out_row = dst + y * dst_w;
                int32_t x = 0;

#if LINKPOINT_OCCLUSION_NEON
                for (; x + 3 < dst_w; x += 4) {
                    const float32x4_t r0a = vld1q_f32(row0 + x * 2);
                    const float32x4_t r0b = vld1q_f32(row0 + x * 2 + 4);
                    const float32x4_t r1a = vld1q_f32(row1 + x * 2);
                    const float32x4_t r1b = vld1q_f32(row1 + x * 2 + 4);
                    const float32x4_t m_a = vmaxq_f32(r0a, r1a);
                    const float32x4_t m_b = vmaxq_f32(r0b, r1b);
#if defined(__aarch64__)
                    const float32x4_t res = vpmaxq_f32(m_a, m_b);
#else
                    const float32x2_t p0 = vpmax_f32(vget_low_f32(m_a), vget_high_f32(m_a));
                    const float32x2_t p1 = vpmax_f32(vget_low_f32(m_b), vget_high_f32(m_b));
                    const float32x4_t res = vcombine_f32(p0, p1);
#endif
                    vst1q_f32(out_row + x, res);
                }
#endif

                for (; x < dst_w; ++x) {
                    const int32_t sx = x * 2;
                    const float m0 = std::max(row0[sx], row0[sx + 1]);
                    const float m1 = std::max(row1[sx], row1[sx + 1]);
                    out_row[x] = std::max(m0, m1);
                }
            }
        } else if (src_w >= 2) {
            // 1-row horizontal reduction (e.g. 2x1 -> 1x1).
            for (int32_t x = 0; x < dst_w; ++x) {
                dst[x] = std::max(src[x * 2], src[x * 2 + 1]);
            }
        } else {
            // 1-column vertical reduction (e.g. 1x2 -> 1x1).
            for (int32_t y = 0; y < dst_h; ++y) {
                dst[y] = std::max(src[y * 2], src[y * 2 + 1]);
            }
        }
    }
}

inline int32_t floor_log2_u32(uint32_t v) {
    int32_t r = 0;
    while (v > 1U) {
        v >>= 1U;
        r++;
    }
    return r;
}

}  // namespace

int32_t hiz_pyramid_float_count(int32_t width, int32_t height) {
    if (!is_power_of_two(width) || !is_power_of_two(height)) {
        return 0;
    }
    // The mip offset buffers hold at most kMaxMipLevels entries.
    if (width > (1 << (kMaxMipLevels - 1)) || height > (1 << (kMaxMipLevels - 1))) return 0;
    int64_t total = 0;
    int32_t w = width;
    int32_t h = height;
    while (true) {
        total += static_cast<int64_t>(w) * h;
        if (total > INT32_MAX) return 0;
        if (w == 1 && h == 1) break;
        w = (w > 1) ? (w >> 1) : 1;
        h = (h > 1) ? (h >> 1) : 1;
    }
    return static_cast<int32_t>(total);
}

int32_t rasterize_occluders_and_build_hiz(
    int32_t width,
    int32_t height,
    const float* view_proj_col_major,
    const float* occluder_boxes,
    int32_t occluder_count,
    float* hiz_pyramid,
    int32_t hiz_capacity) {
    return rasterize_terrain_and_occluders_and_build_hiz(
        width,
        height,
        view_proj_col_major,
        occluder_boxes,
        occluder_count,
        nullptr,
        0,
        0.0f,
        0.0f,
        0.0f,
        0.0f,
        0.0f,
        0.0f,
        hiz_pyramid,
        hiz_capacity);
}

int32_t rasterize_terrain_and_occluders_and_build_hiz(
    int32_t width,
    int32_t height,
    const float* view_proj_col_major,
    const float* occluder_boxes,
    int32_t occluder_count,
    const float* terrain_min_heights,
    int32_t terrain_grid_dim,
    float terrain_cell_size,
    float terrain_skirt_depth,
    float cam_x,
    float cam_y,
    float cam_z,
    float camera_clearance,
    float* hiz_pyramid,
    int32_t hiz_capacity) {
    if (view_proj_col_major == nullptr || hiz_pyramid == nullptr || occluder_count < 0 || terrain_grid_dim < 0) {
        return -1;
    }
    if (occluder_count > 0 && occluder_boxes == nullptr) {
        return -1;
    }
    if (terrain_grid_dim > 0 &&
        (terrain_min_heights == nullptr || terrain_cell_size <= 0.0f || terrain_skirt_depth <= 0.0f)) {
        return -1;
    }
    const int32_t required = hiz_pyramid_float_count(width, height);
    if (required <= 0 || hiz_capacity < required) {
        return -1;
    }

    int32_t offsets[kMaxMipLevels];
    int32_t widths[kMaxMipLevels];
    int32_t heights[kMaxMipLevels];
    const int32_t levels = compute_mip_offsets(width, height, offsets, widths, heights);

    // Clear level 0 depth buffer to far plane (1.0f).
    const int32_t pixel_count = width * height;
    std::fill_n(hiz_pyramid, pixel_count, 1.0f);

    const float half_w = static_cast<float>(width) * 0.5f;
    const float half_h = static_cast<float>(height) * 0.5f;
    int32_t rasterized = 0;

    ClipVert corners[8];
    ClipVert face_in[4];
    ClipVert face_clipped[kMaxClippedVerts];
    ScreenVert screen_verts[kMaxClippedVerts];

    auto rasterize_corners = [&](bool check_frustum_reject) -> bool {
        if (check_frustum_reject) {
            bool all_pos_w = true;
            bool all_left = true;
            bool all_right = true;
            bool all_bottom = true;
            bool all_top = true;
            bool all_far = true;
            for (int32_t c = 0; c < 8; ++c) {
                const float cw = corners[c].w;
                if (cw <= 0.0f) {
                    all_pos_w = false;
                    break;
                }
                if (corners[c].x >= -cw) all_left = false;
                if (corners[c].x <= cw) all_right = false;
                if (corners[c].y >= -cw) all_bottom = false;
                if (corners[c].y <= cw) all_top = false;
                if (corners[c].z <= cw) all_far = false;
            }
            if (all_pos_w && (all_left || all_right || all_bottom || all_top || all_far)) {
                return false;
            }
        }

        bool wrote_face = false;
        for (int32_t f = 0; f < 6; ++f) {
            face_in[0] = corners[kCubeFaces[f][0]];
            face_in[1] = corners[kCubeFaces[f][1]];
            face_in[2] = corners[kCubeFaces[f][2]];
            face_in[3] = corners[kCubeFaces[f][3]];

            const int32_t clipped_count = clip_poly_near_w(face_in, 4, face_clipped);
            if (clipped_count < 3) continue;

            for (int32_t v = 0; v < clipped_count; ++v) {
                const float inv_w = 1.0f / face_clipped[v].w;
                screen_verts[v] = ScreenVert{
                    (face_clipped[v].x * inv_w + 1.0f) * half_w,
                    (1.0f - face_clipped[v].y * inv_w) * half_h,
                    face_clipped[v].z * inv_w,
                };
            }
            rasterize_convex_poly_conservative(screen_verts, clipped_count, width, height, hiz_pyramid);
            wrote_face = true;
        }
        return wrote_face;
    };

    // 1. Rasterize conservative terrain heightfield cells (skipping unloaded NaN cells and underground cameras).
    if (terrain_grid_dim > 0) {
        bool skip_terrain = false;
        if (std::isfinite(cam_x) && std::isfinite(cam_y) && std::isfinite(cam_z) &&
            std::isfinite(camera_clearance)) {
            const float gx_f = std::floor(cam_x / terrain_cell_size);
            const float gy_f = std::floor(cam_y / terrain_cell_size);
            const float grid_dim_f = static_cast<float>(terrain_grid_dim);
            if (gx_f >= 0.0f && gx_f < grid_dim_f && gy_f >= 0.0f && gy_f < grid_dim_f) {
                const int32_t cam_gx = static_cast<int32_t>(gx_f);
                const int32_t cam_gy = static_cast<int32_t>(gy_f);
                if (cam_gx >= 0 && cam_gx < terrain_grid_dim && cam_gy >= 0 && cam_gy < terrain_grid_dim) {
                    const float cam_min_h = terrain_min_heights[cam_gy * terrain_grid_dim + cam_gx];
                    if (std::isfinite(cam_min_h) && cam_z <= cam_min_h + camera_clearance) {
                        skip_terrain = true;
                    }
                }
            }
        }
        if (!skip_terrain) {
            for (int32_t gy = 0; gy < terrain_grid_dim; ++gy) {
                const float y0 = static_cast<float>(gy) * terrain_cell_size;
                const float y1 = y0 + terrain_cell_size;
                const int32_t row_off = gy * terrain_grid_dim;
                for (int32_t gx = 0; gx < terrain_grid_dim; ++gx) {
                    const float min_h = terrain_min_heights[row_off + gx];
                    if (!std::isfinite(min_h)) continue;
                    const float x0 = static_cast<float>(gx) * terrain_cell_size;
                    const float x1 = x0 + terrain_cell_size;
                    const float z1 = min_h;
                    const float z0 = min_h - terrain_skirt_depth;

                    bool any_in_front = false;
                    for (int32_t c = 0; c < 8; ++c) {
                        const float px = (c & 1) ? x1 : x0;
                        const float py = (c & 2) ? y1 : y0;
                        const float pz = (c & 4) ? z1 : z0;
                        corners[c] = transform_point(view_proj_col_major, px, py, pz);
                        if (corners[c].w >= kNearClipW) {
                            any_in_front = true;
                        }
                    }
                    if (!any_in_front) continue;
                    if (rasterize_corners(true)) {
                        rasterized++;
                    }
                }
            }
        }
    }

    // 2. Rasterize conservative opaque oriented box occluders.
    for (int32_t b = 0; b < occluder_count; ++b) {
        const float* box = occluder_boxes + b * kBoxStrideFloats;
        const float cx = box[0], cy = box[1], cz = box[2];
        const float axx = box[3], axy = box[4], axz = box[5];
        const float ayx = box[6], ayy = box[7], ayz = box[8];
        const float azx = box[9], azy = box[10], azz = box[11];

        bool any_in_front = false;
        for (int32_t c = 0; c < 8; ++c) {
            const float sx = (c & 1) ? 1.0f : -1.0f;
            const float sy = (c & 2) ? 1.0f : -1.0f;
            const float sz = (c & 4) ? 1.0f : -1.0f;
            const float px = cx + sx * axx + sy * ayx + sz * azx;
            const float py = cy + sx * axy + sy * ayy + sz * azy;
            const float pz = cz + sx * axz + sy * ayz + sz * azz;
            corners[c] = transform_point(view_proj_col_major, px, py, pz);
            if (corners[c].w >= kNearClipW) {
                any_in_front = true;
            }
        }
        if (!any_in_front) continue;

        if (rasterize_corners(false)) {
            rasterized++;
        }
    }

    build_hiz_pyramid(levels, offsets, widths, heights, hiz_pyramid);
    return rasterized;
}

int32_t test_boxes_against_hiz(
    int32_t width,
    int32_t height,
    const float* view_proj_col_major,
    const float* hiz_pyramid,
    int32_t hiz_capacity,
    const float* test_boxes,
    int32_t test_count,
    uint8_t* out_occluded) {
    if (view_proj_col_major == nullptr || hiz_pyramid == nullptr || test_count < 0) {
        return -1;
    }
    if (test_count > 0 && (test_boxes == nullptr || out_occluded == nullptr)) {
        return -1;
    }
    const int32_t required = hiz_pyramid_float_count(width, height);
    if (required <= 0 || hiz_capacity < required) {
        return -1;
    }

    int32_t offsets[kMaxMipLevels];
    int32_t widths[kMaxMipLevels];
    int32_t heights[kMaxMipLevels];
    const int32_t levels = compute_mip_offsets(width, height, offsets, widths, heights);

    const float half_w = static_cast<float>(width) * 0.5f;
    const float half_h = static_cast<float>(height) * 0.5f;
    const float max_x_bound = static_cast<float>(width - 1);
    const float max_y_bound = static_cast<float>(height - 1);

    int32_t occluded_count = 0;

    for (int32_t b = 0; b < test_count; ++b) {
        const float* box = test_boxes + b * kBoxStrideFloats;
        const float cx = box[0], cy = box[1], cz = box[2];
        const float axx = box[3], axy = box[4], axz = box[5];
        const float ayx = box[6], ayy = box[7], ayz = box[8];
        const float azx = box[9], azy = box[10], azz = box[11];

        float min_sx = max_x_bound;
        float max_sx = 0.0f;
        float min_sy = max_y_bound;
        float max_sy = 0.0f;
        float min_z = 1.0f;
        bool crosses_near = false;

        for (int32_t c = 0; c < 8; ++c) {
            const float sx = (c & 1) ? 1.0f : -1.0f;
            const float sy = (c & 2) ? 1.0f : -1.0f;
            const float sz = (c & 4) ? 1.0f : -1.0f;
            const float px = cx + sx * axx + sy * ayx + sz * azx;
            const float py = cy + sx * axy + sy * ayy + sz * azy;
            const float pz = cz + sx * axz + sy * ayz + sz * azz;
            const ClipVert cv = transform_point(view_proj_col_major, px, py, pz);
            if (cv.w <= kNearClipW) {
                crosses_near = true;
                break;
            }
            const float inv_w = 1.0f / cv.w;
            const float px_s = (cv.x * inv_w + 1.0f) * half_w;
            const float py_s = (1.0f - cv.y * inv_w) * half_h;
            const float pz_s = cv.z * inv_w;
            min_sx = std::min(min_sx, px_s);
            max_sx = std::max(max_sx, px_s);
            min_sy = std::min(min_sy, py_s);
            max_sy = std::max(max_sy, py_s);
            min_z = std::min(min_z, pz_s);
        }

        if (crosses_near || min_z <= 0.0f) {
            out_occluded[b] = 0;
            continue;
        }

        // If the projected AABB lies completely outside the depth buffer, leave it to frustum culler.
        if (max_sx < 0.0f || min_sx > max_x_bound || max_sy < 0.0f || min_sy > max_y_bound) {
            out_occluded[b] = 0;
            continue;
        }

        const int32_t x0 = std::max(0, static_cast<int32_t>(std::floor(min_sx)));
        const int32_t x1 = std::min(width - 1, static_cast<int32_t>(std::floor(max_sx)));
        const int32_t y0 = std::max(0, static_cast<int32_t>(std::floor(min_sy)));
        const int32_t y1 = std::min(height - 1, static_cast<int32_t>(std::floor(max_sy)));
        if (x0 > x1 || y0 > y1) {
            out_occluded[b] = 0;
            continue;
        }

        const int32_t span = std::max(x1 - x0 + 1, y1 - y0 + 1);
        int32_t mip = (span > 1) ? floor_log2_u32(static_cast<uint32_t>(span)) : 0;
        if (mip >= levels) mip = levels - 1;

        // Advance mip if the footprint still spans more than 2 texels along either axis.
        while (mip + 1 < levels) {
            const int32_t mx0 = std::min(widths[mip] - 1, x0 >> mip);
            const int32_t mx1 = std::min(widths[mip] - 1, x1 >> mip);
            const int32_t my0 = std::min(heights[mip] - 1, y0 >> mip);
            const int32_t my1 = std::min(heights[mip] - 1, y1 >> mip);
            if ((mx1 - mx0) <= 1 && (my1 - my0) <= 1) break;
            mip++;
        }

        const float* mip_buf = hiz_pyramid + offsets[mip];
        const int32_t mw = widths[mip];
        const int32_t mh = heights[mip];
        const int32_t mx0 = std::min(mw - 1, x0 >> mip);
        const int32_t mx1 = std::min(mw - 1, x1 >> mip);
        const int32_t my0 = std::min(mh - 1, y0 >> mip);
        const int32_t my1 = std::min(mh - 1, y1 >> mip);

        float max_occ_z = 0.0f;
        for (int32_t my = my0; my <= my1; ++my) {
            const float* row = mip_buf + my * mw;
            for (int32_t mx = mx0; mx <= mx1; ++mx) {
                max_occ_z = std::max(max_occ_z, row[mx]);
            }
        }

        const bool occluded = min_z > (max_occ_z + kDepthBias);
        out_occluded[b] = occluded ? 1 : 0;
        if (occluded) {
            occluded_count++;
        }
    }

    return occluded_count;
}

}  // namespace linkpoint::occlusion
