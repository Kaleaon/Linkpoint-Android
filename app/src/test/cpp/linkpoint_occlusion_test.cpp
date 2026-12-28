#include "linkpoint_occlusion.h"

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <vector>

namespace {

#define CHECK(cond, msg)                                                           \
    do {                                                                           \
        if (!(cond)) {                                                             \
            std::fprintf(stderr, "FAIL (%s:%d): %s\n", __FILE__, __LINE__, msg);   \
            std::exit(1);                                                          \
        }                                                                          \
    } while (0)

void build_z_up_view_proj(
    float eye_x, float eye_y, float eye_z,
    float fwd_x, float fwd_y, float fwd_z,
    float up_x, float up_y, float up_z,
    float fov_y_deg, float aspect, float near_z, float far_z,
    float out_m[16]) {
    const float fl = std::sqrt(fwd_x * fwd_x + fwd_y * fwd_y + fwd_z * fwd_z);
    const float fx_v = fwd_x / fl, fy_v = fwd_y / fl, fz_v = fwd_z / fl;
    // right = normalize(fwd x up)
    float rx = fy_v * up_z - fz_v * up_y;
    float ry = fz_v * up_x - fx_v * up_z;
    float rz = fx_v * up_y - fy_v * up_x;
    const float rl = std::sqrt(rx * rx + ry * ry + rz * rz);
    rx /= rl; ry /= rl; rz /= rl;
    // trueUp = right x fwd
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

    // Column-major 4x4 matrix.
    out_m[0] = rx * fx;   out_m[1] = ux * fy;   out_m[2] = fx_v * a;     out_m[3] = fx_v;
    out_m[4] = ry * fx;   out_m[5] = uy * fy;   out_m[6] = fy_v * a;     out_m[7] = fy_v;
    out_m[8] = rz * fx;   out_m[9] = uz * fy;   out_m[10] = fz_v * a;    out_m[11] = fz_v;
    out_m[12] = tx * fx;  out_m[13] = ty * fy;  out_m[14] = tz * a + b;  out_m[15] = tz;
}

void write_aabb(float* dst, float cx, float cy, float cz, float hx, float hy, float hz) {
    dst[0] = cx; dst[1] = cy; dst[2] = cz;
    dst[3] = hx; dst[4] = 0.0f; dst[5] = 0.0f;
    dst[6] = 0.0f; dst[7] = hy; dst[8] = 0.0f;
    dst[9] = 0.0f; dst[10] = 0.0f; dst[11] = hz;
}

void test_pyramid_size_and_invariants() {
    const int32_t w = linkpoint::occlusion::kDefaultWidth;
    const int32_t h = linkpoint::occlusion::kDefaultHeight;
    const int32_t count = linkpoint::occlusion::hiz_pyramid_float_count(w, h);
    CHECK(count == 43691, "256x128 Hi-Z pyramid should have 43691 floats");
    CHECK(linkpoint::occlusion::hiz_pyramid_float_count(0, 128) == 0, "zero width rejected");
    CHECK(linkpoint::occlusion::hiz_pyramid_float_count(200, 128) == 0, "non-pow2 width rejected");

    float vp[16];
    build_z_up_view_proj(0, 0, 2, 0, 1, 0, 0, 0, 1, 60.0f, 16.0f / 9.0f, 0.1f, 256.0f, vp);

    float occ[12];
    write_aabb(occ, 0.0f, 12.0f, 2.0f, 8.0f, 0.5f, 5.0f);

    std::vector<float> hiz(static_cast<size_t>(count), 1.0f);
    const int32_t rast = linkpoint::occlusion::rasterize_occluders_and_build_hiz(
        w, h, vp, occ, 1, hiz.data(), count);
    CHECK(rast == 1, "expected 1 rasterized occluder");

    // Verify level 0 center pixel was written with depth < 1.0f.
    const float center_z = hiz[static_cast<size_t>((h / 2) * w + (w / 2))];
    CHECK(center_z > 0.0f && center_z < 0.995f, "center pixel should be covered by wall");

    // Verify Hi-Z mip 1 equals max of 2x2 block in mip 0.
    const int32_t lvl1_off = w * h;
    for (int32_t y = 0; y < h / 2; ++y) {
        for (int32_t x = 0; x < w / 2; ++x) {
            const float m00 = hiz[static_cast<size_t>((y * 2) * w + (x * 2))];
            const float m10 = hiz[static_cast<size_t>((y * 2) * w + (x * 2 + 1))];
            const float m01 = hiz[static_cast<size_t>((y * 2 + 1) * w + (x * 2))];
            const float m11 = hiz[static_cast<size_t>((y * 2 + 1) * w + (x * 2 + 1))];
            const float expected = std::max(std::max(m00, m10), std::max(m01, m11));
            const float actual = hiz[static_cast<size_t>(lvl1_off + y * (w / 2) + x)];
            CHECK(std::fabs(actual - expected) < 1e-7f, "Hi-Z mip 1 must equal 2x2 max of mip 0");
        }
    }
}

void test_occluded_vs_visible_and_near_clip() {
    const int32_t w = linkpoint::occlusion::kDefaultWidth;
    const int32_t h = linkpoint::occlusion::kDefaultHeight;
    const int32_t count = linkpoint::occlusion::hiz_pyramid_float_count(w, h);
    float vp[16];
    build_z_up_view_proj(0, 0, 2, 0, 1, 0, 0, 0, 1, 60.0f, 16.0f / 9.0f, 0.1f, 256.0f, vp);

    // Large wall at y = 12, x in [-8, 8], z in [-3, 7].
    float occ[12];
    write_aabb(occ, 0.0f, 12.0f, 2.0f, 8.0f, 0.5f, 5.0f);

    std::vector<float> hiz(static_cast<size_t>(count), 1.0f);
    CHECK(linkpoint::occlusion::rasterize_occluders_and_build_hiz(
              w, h, vp, occ, 1, hiz.data(), count) == 1,
          "wall rasterized");

    float boxes[4 * 12];
    // 0: Behind wall (y = 25, x = 0, z = 2) -> OCCLUDED
    write_aabb(boxes + 0 * 12, 0.0f, 25.0f, 2.0f, 1.0f, 1.0f, 1.0f);
    // 1: In front of wall (y = 6, x = 0, z = 2) -> VISIBLE
    write_aabb(boxes + 1 * 12, 0.0f, 6.0f, 2.0f, 1.0f, 1.0f, 1.0f);
    // 2: Beside wall (y = 25, x = 20, z = 2) -> VISIBLE
    write_aabb(boxes + 2 * 12, 20.0f, 25.0f, 2.0f, 1.0f, 1.0f, 1.0f);
    // 3: Spanning camera near plane (y = 0, x = 0, z = 2) -> VISIBLE
    write_aabb(boxes + 3 * 12, 0.0f, 0.0f, 2.0f, 1.0f, 1.0f, 1.0f);

    uint8_t out[4] = {0, 0, 0, 0};
    const int32_t occ_count = linkpoint::occlusion::test_boxes_against_hiz(
        w, h, vp, hiz.data(), count, boxes, 4, out);
    CHECK(occ_count == 1, "exactly 1 box should be occluded");
    CHECK(out[0] == 1, "box behind wall must be occluded");
    CHECK(out[1] == 0, "box in front of wall must be visible");
    CHECK(out[2] == 0, "box beside wall must be visible");
    CHECK(out[3] == 0, "box crossing near plane must be visible");
}

void test_inner_conservative_thin_sliver_never_over_occludes() {
    const int32_t w = linkpoint::occlusion::kDefaultWidth;
    const int32_t h = linkpoint::occlusion::kDefaultHeight;
    const int32_t count = linkpoint::occlusion::hiz_pyramid_float_count(w, h);
    float vp[16];
    build_z_up_view_proj(0, 0, 2, 0, 1, 0, 0, 0, 1, 60.0f, 16.0f / 9.0f, 0.1f, 256.0f, vp);

    // Sub-pixel thin vertical pole at y = 20 (width 0.02m -> < 1 pixel wide at 256px).
    float occ[12];
    write_aabb(occ, 0.0f, 20.0f, 2.0f, 0.01f, 0.01f, 4.0f);

    std::vector<float> hiz(static_cast<size_t>(count), 1.0f);
    linkpoint::occlusion::rasterize_occluders_and_build_hiz(w, h, vp, occ, 1, hiz.data(), count);

    // Every pixel in mip 0 should remain 1.0f because the sliver never covers a full pixel square.
    for (int32_t i = 0; i < w * h; ++i) {
        CHECK(hiz[static_cast<size_t>(i)] == 1.0f, "sub-pixel sliver must not write depth");
    }
}

void test_dense_scene_128_occluders_1000_boxes_correctness() {
    const int32_t w = linkpoint::occlusion::kDefaultWidth;
    const int32_t h = linkpoint::occlusion::kDefaultHeight;
    const int32_t count = linkpoint::occlusion::hiz_pyramid_float_count(w, h);
    float vp[16];
    build_z_up_view_proj(0, 0, 2, 0, 1, 0, 0, 0, 1, 60.0f, 16.0f / 9.0f, 0.1f, 256.0f, vp);

    std::vector<float> occluders(128 * 12);
    for (int i = 0; i < 128; ++i) {
        const float x = static_cast<float>((i % 16) - 8) * 3.0f;
        const float y = 10.0f + static_cast<float>(i / 16) * 6.0f;
        write_aabb(occluders.data() + i * 12, x, y, 2.5f, 1.5f, 0.3f, 2.5f);
    }
    std::vector<float> test_boxes(1000 * 12);
    for (int i = 0; i < 1000; ++i) {
        const float x = static_cast<float>((i % 25) - 12) * 2.0f;
        const float y = 15.0f + static_cast<float>(i / 25) * 3.0f;
        write_aabb(test_boxes.data() + i * 12, x, y, 2.0f, 0.6f, 0.6f, 1.0f);
    }
    std::vector<float> hiz(static_cast<size_t>(count), 1.0f);
    std::vector<uint8_t> out(1000, 0);

    const int32_t rasterized = linkpoint::occlusion::rasterize_occluders_and_build_hiz(
        w, h, vp, occluders.data(), 128, hiz.data(), count);
    CHECK(rasterized > 0, "dense scene should rasterize occluders");

    const int32_t occluded = linkpoint::occlusion::test_boxes_against_hiz(
        w, h, vp, hiz.data(), count, test_boxes.data(), 1000, out.data());
    CHECK(occluded > 0 && occluded <= 1000, "dense scene should occlude boxes behind walls");

    int32_t flagged = 0;
    for (uint8_t flag : out) {
        CHECK(flag == 0 || flag == 1, "occlusion flag must be boolean 0 or 1");
        flagged += flag;
    }
    CHECK(flagged == occluded, "returned occluded count must match flagged output entries");
}

void test_terrain_heightfield_occludes_behind_hill_and_keeps_crest_visible() {
    const int32_t w = linkpoint::occlusion::kDefaultWidth;
    const int32_t h = linkpoint::occlusion::kDefaultHeight;
    const int32_t count = linkpoint::occlusion::hiz_pyramid_float_count(w, h);
    float vp[16];
    build_z_up_view_proj(128.0f, 80.0f, 25.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 60.0f, 16.0f / 9.0f, 0.1f, 256.0f, vp);

    const int32_t grid_dim = 32;
    const float cell_size = 8.0f;
    const float skirt_depth = 64.0f;
    std::vector<float> terrain(static_cast<size_t>(grid_dim * grid_dim), 19.5f);
    // Ridge spanning y in [120..136], x in [96..160] at conservative height 44.5m.
    for (int32_t gy = 15; gy <= 16; ++gy) {
        for (int32_t gx = 12; gx <= 19; ++gx) {
            terrain[static_cast<size_t>(gy * grid_dim + gx)] = 44.5f;
        }
    }

    std::vector<float> hiz(static_cast<size_t>(count), 1.0f);
    const int32_t rasterized = linkpoint::occlusion::rasterize_terrain_and_occluders_and_build_hiz(
        w, h, vp, nullptr, 0, terrain.data(), grid_dim, cell_size, skirt_depth,
        128.0f, 80.0f, 25.0f, 1.0f, hiz.data(), count);
    CHECK(rasterized > 0, "terrain alone should rasterize into Hi-Z pyramid");

    float boxes[2 * 12];
    // 0: Hidden behind hill at y = 165, z = 23 -> OCCLUDED
    write_aabb(boxes + 0 * 12, 128.0f, 165.0f, 23.0f, 1.0f, 1.0f, 1.0f);
    // 1: Resting on hill crest at y = 128, z = 46.5 -> VISIBLE
    write_aabb(boxes + 1 * 12, 128.0f, 128.0f, 46.5f, 1.0f, 1.0f, 1.0f);

    uint8_t out[2] = {0, 0};
    const int32_t occluded = linkpoint::occlusion::test_boxes_against_hiz(
        w, h, vp, hiz.data(), count, boxes, 2, out);
    CHECK(occluded == 1, "only box behind terrain hill should be occluded");
    CHECK(out[0] == 1, "box behind terrain hill must be occluded");
    CHECK(out[1] == 0, "box resting on terrain hill crest must stay visible");

    // Unloaded terrain (all NaN) must not occlude anything.
    std::vector<float> unloaded(static_cast<size_t>(grid_dim * grid_dim), NAN);
    const int32_t rast_unloaded = linkpoint::occlusion::rasterize_terrain_and_occluders_and_build_hiz(
        w, h, vp, nullptr, 0, unloaded.data(), grid_dim, cell_size, skirt_depth,
        128.0f, 80.0f, 25.0f, 1.0f, hiz.data(), count);
    CHECK(rast_unloaded == 0, "unloaded NaN terrain cells must not rasterize");
}

void test_terrain_altitude_gating_underground_grazing_and_out_of_bounds() {
    const int32_t w = linkpoint::occlusion::kDefaultWidth;
    const int32_t h = linkpoint::occlusion::kDefaultHeight;
    const int32_t count = linkpoint::occlusion::hiz_pyramid_float_count(w, h);
    const int32_t grid_dim = 32;
    const float cell_size = 8.0f;
    const float skirt_depth = 64.0f;
    const float clearance = 1.0f;

    std::vector<float> terrain(static_cast<size_t>(grid_dim * grid_dim), 19.5f);
    for (int32_t gy = 15; gy <= 16; ++gy) {
        for (int32_t gx = 12; gx <= 19; ++gx) {
            terrain[static_cast<size_t>(gy * grid_dim + gx)] = 44.5f;
        }
    }

    // 1. Underground camera at z = 10m: terrain skirts must be skipped, while solid indoor wall still occludes.
    float vp_under[16];
    build_z_up_view_proj(128.0f, 80.0f, 10.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 60.0f, 16.0f / 9.0f, 0.1f, 256.0f, vp_under);
    std::vector<float> hiz(static_cast<size_t>(count), 1.0f);

    const int32_t rast_under_terrain_only = linkpoint::occlusion::rasterize_terrain_and_occluders_and_build_hiz(
        w, h, vp_under, nullptr, 0, terrain.data(), grid_dim, cell_size, skirt_depth,
        128.0f, 80.0f, 10.0f, clearance, hiz.data(), count);
    CHECK(rast_under_terrain_only == 0, "underground camera must skip terrain rasterization");

    float wall[12];
    write_aabb(wall, 138.0f, 98.0f, 10.0f, 6.0f, 0.25f, 5.0f);
    const int32_t rast_under_with_wall = linkpoint::occlusion::rasterize_terrain_and_occluders_and_build_hiz(
        w, h, vp_under, wall, 1, terrain.data(), grid_dim, cell_size, skirt_depth,
        128.0f, 80.0f, 10.0f, clearance, hiz.data(), count);
    CHECK(rast_under_with_wall == 1, "underground camera must still rasterize opaque box occluders");

    float test_boxes[2 * 12];
    // 0: Open underground object 25m away -> VISIBLE
    write_aabb(test_boxes + 0 * 12, 112.0f, 105.0f, 10.0f, 1.0f, 1.0f, 1.0f);
    // 1: Object behind indoor wall -> OCCLUDED
    write_aabb(test_boxes + 1 * 12, 144.0f, 110.0f, 10.0f, 0.75f, 0.75f, 0.75f);
    uint8_t out[2] = {0, 0};
    const int32_t occluded = linkpoint::occlusion::test_boxes_against_hiz(
        w, h, vp_under, hiz.data(), count, test_boxes, 2, out);
    CHECK(occluded == 1, "underground scene should only occlude object behind indoor wall");
    CHECK(out[0] == 0, "open underground object beyond 8m must stay visible");
    CHECK(out[1] == 1, "object behind indoor wall must stay occluded underground");

    // 2. Grazing camera at minH + clearance (19.5 + 1.0 = 20.5m) must also skip terrain.
    float vp_grazing[16];
    build_z_up_view_proj(128.0f, 80.0f, 20.5f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 60.0f, 16.0f / 9.0f, 0.1f, 256.0f, vp_grazing);
    const int32_t rast_grazing = linkpoint::occlusion::rasterize_terrain_and_occluders_and_build_hiz(
        w, h, vp_grazing, nullptr, 0, terrain.data(), grid_dim, cell_size, skirt_depth,
        128.0f, 80.0f, 20.5f, clearance, hiz.data(), count);
    CHECK(rast_grazing == 0, "grazing camera at minH + clearance must skip terrain rasterization");

    // 3. Camera outside region bounds [0, 256) must NOT skip valid distant terrain occluders.
    float vp_outside[16];
    build_z_up_view_proj(128.0f, -10.0f, 25.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 60.0f, 16.0f / 9.0f, 0.1f, 256.0f, vp_outside);
    const int32_t rast_outside = linkpoint::occlusion::rasterize_terrain_and_occluders_and_build_hiz(
        w, h, vp_outside, nullptr, 0, terrain.data(), grid_dim, cell_size, skirt_depth,
        128.0f, -10.0f, 25.0f, clearance, hiz.data(), count);
    CHECK(rast_outside > 0, "camera outside region bounds must still rasterize distant terrain");
}

}  // namespace

int main() {
    test_pyramid_size_and_invariants();
    test_occluded_vs_visible_and_near_clip();
    test_inner_conservative_thin_sliver_never_over_occludes();
    test_dense_scene_128_occluders_1000_boxes_correctness();
    test_terrain_heightfield_occludes_behind_hill_and_keeps_crest_visible();
    test_terrain_altitude_gating_underground_grazing_and_out_of_bounds();
    std::printf("linkpoint_occlusion_test: ALL PASSED\n");
    return 0;
}
