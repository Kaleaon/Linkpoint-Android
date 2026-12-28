#ifndef LINKPOINT_OCCLUSION_H_
#define LINKPOINT_OCCLUSION_H_

#include <cstdint>

namespace linkpoint::occlusion {

/** Default low-resolution software depth buffer width (power of two). */
inline constexpr int32_t kDefaultWidth = 256;

/** Default low-resolution software depth buffer height (power of two). */
inline constexpr int32_t kDefaultHeight = 128;

/** Number of floats per oriented bounding box: center(3) + axisX(3) + axisY(3) + axisZ(3). */
inline constexpr int32_t kBoxStrideFloats = 12;

/**
 * Total number of floats required for a full Hi-Z mip pyramid starting at [width] x [height]
 * down to 1x1, or 0 if dimensions are invalid (non-positive or not powers of two).
 */
int32_t hiz_pyramid_float_count(int32_t width, int32_t height);

/**
 * Clears the [width] x [height] depth buffer to 1.0f (far plane), rasterizes [occluder_count]
 * conservative opaque oriented boxes (12 floats each) using inner-conservative quad coverage,
 * and constructs the conservative max-depth Hi-Z mip pyramid in [hiz_pyramid].
 *
 * Returns the number of occluder boxes rasterized (at least one front-facing clipped face),
 * or -1 on invalid arguments.
 */
int32_t rasterize_occluders_and_build_hiz(
    int32_t width,
    int32_t height,
    const float* view_proj_col_major,
    const float* occluder_boxes,
    int32_t occluder_count,
    float* hiz_pyramid,
    int32_t hiz_capacity);

/**
 * Clears the [width] x [height] depth buffer to 1.0f (far plane), rasterizes optional conservative
 * terrain heightfield cells ([terrain_grid_dim] x [terrain_grid_dim] minimum heights, NaN for
 * unloaded cells) and [occluder_count] oriented boxes (12 floats each), and builds the Hi-Z mip
 * pyramid in [hiz_pyramid].
 *
 * Returns the number of terrain cells + occluder boxes rasterized, or -1 on invalid arguments.
 */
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
    int32_t hiz_capacity);

/**
 * Tests [test_count] oriented bounding boxes (12 floats each) conservatively against [hiz_pyramid].
 * Writes 1 into [out_occluded[i]] iff box i is strictly occluded behind the Hi-Z pyramid, else 0.
 *
 * Returns the number of occluded boxes, or -1 on invalid arguments.
 */
int32_t test_boxes_against_hiz(
    int32_t width,
    int32_t height,
    const float* view_proj_col_major,
    const float* hiz_pyramid,
    int32_t hiz_capacity,
    const float* test_boxes,
    int32_t test_count,
    uint8_t* out_occluded);

}  // namespace linkpoint::occlusion

#endif  // LINKPOINT_OCCLUSION_H_
