#include "linkpoint_occlusion.h"

#include <jni.h>
#include <cstdint>

extern "C" {

JNIEXPORT jboolean JNICALL
Java_app_linkpoint_viewer_world_shared_NativeSoftwareOcclusionRasterizer_nativeIsAvailable(
    JNIEnv* /* env */,
    jclass /* clazz */) {
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_app_linkpoint_viewer_world_shared_NativeSoftwareOcclusionRasterizer_nativeRasterizeAndBuildHiZ(
    JNIEnv* env,
    jclass /* clazz */,
    jint width,
    jint height,
    jfloatArray view_proj_arr,
    jfloatArray occluder_boxes_arr,
    jint occluder_count,
    jfloatArray hiz_pyramid_arr) {
    if (env == nullptr || view_proj_arr == nullptr || hiz_pyramid_arr == nullptr || occluder_count < 0) {
        return -1;
    }
    if (env->GetArrayLength(view_proj_arr) < 16) {
        return -1;
    }
    const jint hiz_len = env->GetArrayLength(hiz_pyramid_arr);
    const int32_t required = linkpoint::occlusion::hiz_pyramid_float_count(width, height);
    if (required <= 0 || hiz_len < required) {
        return -1;
    }
    if (occluder_count > 0) {
        if (occluder_boxes_arr == nullptr ||
            occluder_count > env->GetArrayLength(occluder_boxes_arr) / linkpoint::occlusion::kBoxStrideFloats) {
            return -1;
        }
    }

    jfloat* view_proj = env->GetFloatArrayElements(view_proj_arr, nullptr);
    if (view_proj == nullptr) {
        return -1;
    }
    jfloat* occluder_boxes =
        (occluder_count > 0) ? env->GetFloatArrayElements(occluder_boxes_arr, nullptr) : nullptr;
    if (occluder_count > 0 && occluder_boxes == nullptr) {
        env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
        return -1;
    }
    jfloat* hiz_pyramid = env->GetFloatArrayElements(hiz_pyramid_arr, nullptr);
    if (hiz_pyramid == nullptr) {
        if (occluder_boxes != nullptr) {
            env->ReleaseFloatArrayElements(occluder_boxes_arr, occluder_boxes, JNI_ABORT);
        }
        env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
        return -1;
    }

    const int32_t rasterized = linkpoint::occlusion::rasterize_occluders_and_build_hiz(
        width,
        height,
        view_proj,
        occluder_boxes,
        occluder_count,
        hiz_pyramid,
        hiz_len);

    env->ReleaseFloatArrayElements(hiz_pyramid_arr, hiz_pyramid, 0);
    if (occluder_boxes != nullptr) {
        env->ReleaseFloatArrayElements(occluder_boxes_arr, occluder_boxes, JNI_ABORT);
    }
    env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
    return static_cast<jint>(rasterized);
}

JNIEXPORT jint JNICALL
Java_app_linkpoint_viewer_world_shared_NativeSoftwareOcclusionRasterizer_nativeRasterizeWithTerrainAndBuildHiZ(
    JNIEnv* env,
    jclass /* clazz */,
    jint width,
    jint height,
    jfloatArray view_proj_arr,
    jfloatArray occluder_boxes_arr,
    jint occluder_count,
    jfloatArray terrain_min_heights_arr,
    jint terrain_grid_dim,
    jfloat terrain_cell_size,
    jfloat terrain_skirt_depth,
    jfloat cam_x,
    jfloat cam_y,
    jfloat cam_z,
    jfloat camera_clearance,
    jfloatArray hiz_pyramid_arr) {
    if (env == nullptr || view_proj_arr == nullptr || hiz_pyramid_arr == nullptr ||
        occluder_count < 0 || terrain_grid_dim < 0) {
        return -1;
    }
    if (env->GetArrayLength(view_proj_arr) < 16) {
        return -1;
    }
    const jint hiz_len = env->GetArrayLength(hiz_pyramid_arr);
    const int32_t required = linkpoint::occlusion::hiz_pyramid_float_count(width, height);
    if (required <= 0 || hiz_len < required) {
        return -1;
    }
    if (occluder_count > 0) {
        if (occluder_boxes_arr == nullptr ||
            occluder_count > env->GetArrayLength(occluder_boxes_arr) / linkpoint::occlusion::kBoxStrideFloats) {
            return -1;
        }
    }
    const int64_t terrain_cells = static_cast<int64_t>(terrain_grid_dim) * terrain_grid_dim;
    if (terrain_grid_dim > 0) {
        if (terrain_min_heights_arr == nullptr ||
            terrain_cells > env->GetArrayLength(terrain_min_heights_arr)) {
            return -1;
        }
    }

    jfloat* view_proj = env->GetFloatArrayElements(view_proj_arr, nullptr);
    if (view_proj == nullptr) {
        return -1;
    }
    jfloat* occluder_boxes =
        (occluder_count > 0) ? env->GetFloatArrayElements(occluder_boxes_arr, nullptr) : nullptr;
    if (occluder_count > 0 && occluder_boxes == nullptr) {
        env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
        return -1;
    }
    jfloat* terrain_min_heights =
        (terrain_grid_dim > 0) ? env->GetFloatArrayElements(terrain_min_heights_arr, nullptr) : nullptr;
    if (terrain_grid_dim > 0 && terrain_min_heights == nullptr) {
        if (occluder_boxes != nullptr) {
            env->ReleaseFloatArrayElements(occluder_boxes_arr, occluder_boxes, JNI_ABORT);
        }
        env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
        return -1;
    }
    jfloat* hiz_pyramid = env->GetFloatArrayElements(hiz_pyramid_arr, nullptr);
    if (hiz_pyramid == nullptr) {
        if (terrain_min_heights != nullptr) {
            env->ReleaseFloatArrayElements(terrain_min_heights_arr, terrain_min_heights, JNI_ABORT);
        }
        if (occluder_boxes != nullptr) {
            env->ReleaseFloatArrayElements(occluder_boxes_arr, occluder_boxes, JNI_ABORT);
        }
        env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
        return -1;
    }

    const int32_t rasterized = linkpoint::occlusion::rasterize_terrain_and_occluders_and_build_hiz(
        width,
        height,
        view_proj,
        occluder_boxes,
        occluder_count,
        terrain_min_heights,
        terrain_grid_dim,
        terrain_cell_size,
        terrain_skirt_depth,
        cam_x,
        cam_y,
        cam_z,
        camera_clearance,
        hiz_pyramid,
        hiz_len);

    env->ReleaseFloatArrayElements(hiz_pyramid_arr, hiz_pyramid, 0);
    if (terrain_min_heights != nullptr) {
        env->ReleaseFloatArrayElements(terrain_min_heights_arr, terrain_min_heights, JNI_ABORT);
    }
    if (occluder_boxes != nullptr) {
        env->ReleaseFloatArrayElements(occluder_boxes_arr, occluder_boxes, JNI_ABORT);
    }
    env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
    return static_cast<jint>(rasterized);
}

JNIEXPORT jint JNICALL
Java_app_linkpoint_viewer_world_shared_NativeSoftwareOcclusionRasterizer_nativeTestBoxes(
    JNIEnv* env,
    jclass /* clazz */,
    jint width,
    jint height,
    jfloatArray view_proj_arr,
    jfloatArray hiz_pyramid_arr,
    jfloatArray test_boxes_arr,
    jint test_count,
    jbyteArray out_occluded_arr) {
    if (env == nullptr || view_proj_arr == nullptr || hiz_pyramid_arr == nullptr || test_count < 0) {
        return -1;
    }
    if (test_count == 0) {
        return 0;
    }
    if (test_boxes_arr == nullptr || out_occluded_arr == nullptr) {
        return -1;
    }
    if (env->GetArrayLength(view_proj_arr) < 16) {
        return -1;
    }
    const jint hiz_len = env->GetArrayLength(hiz_pyramid_arr);
    const int32_t required = linkpoint::occlusion::hiz_pyramid_float_count(width, height);
    if (required <= 0 || hiz_len < required) {
        return -1;
    }
    if (test_count > env->GetArrayLength(test_boxes_arr) / linkpoint::occlusion::kBoxStrideFloats ||
        env->GetArrayLength(out_occluded_arr) < test_count) {
        return -1;
    }

    jfloat* view_proj = env->GetFloatArrayElements(view_proj_arr, nullptr);
    if (view_proj == nullptr) {
        return -1;
    }
    jfloat* hiz_pyramid = env->GetFloatArrayElements(hiz_pyramid_arr, nullptr);
    if (hiz_pyramid == nullptr) {
        env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
        return -1;
    }
    jfloat* test_boxes = env->GetFloatArrayElements(test_boxes_arr, nullptr);
    if (test_boxes == nullptr) {
        env->ReleaseFloatArrayElements(hiz_pyramid_arr, hiz_pyramid, JNI_ABORT);
        env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
        return -1;
    }
    jbyte* out_occluded = env->GetByteArrayElements(out_occluded_arr, nullptr);
    if (out_occluded == nullptr) {
        env->ReleaseFloatArrayElements(test_boxes_arr, test_boxes, JNI_ABORT);
        env->ReleaseFloatArrayElements(hiz_pyramid_arr, hiz_pyramid, JNI_ABORT);
        env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
        return -1;
    }

    const int32_t occluded = linkpoint::occlusion::test_boxes_against_hiz(
        width,
        height,
        view_proj,
        hiz_pyramid,
        hiz_len,
        test_boxes,
        test_count,
        reinterpret_cast<uint8_t*>(out_occluded));

    env->ReleaseByteArrayElements(out_occluded_arr, out_occluded, 0);
    env->ReleaseFloatArrayElements(test_boxes_arr, test_boxes, JNI_ABORT);
    env->ReleaseFloatArrayElements(hiz_pyramid_arr, hiz_pyramid, JNI_ABORT);
    env->ReleaseFloatArrayElements(view_proj_arr, view_proj, JNI_ABORT);
    return static_cast<jint>(occluded);
}

}  // extern "C"
