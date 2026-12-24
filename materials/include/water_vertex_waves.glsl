// Shared camera-centered LOD grid snapping and four-wave analytic vertex displacement.
// Included in materials/water.mat, materials/water_lit.mat, and materials/underwater.mat so
// above-water, shadow-receiving lit water, and underwater surfaces displace identically.
// Pure analytic math with zero vertex texture fetches (preserves the 7-sampler ceiling on
// water.mat and water_lit.mat).
const float WATER_GRID_SNAP_STEP = 8.0;
const float WATER_GRID_RADIUS = 1536.0;
const float WATER_BOUNDS_MIN = 128.0 - 1536.0;
const float WATER_BOUNDS_MAX = 128.0 + 1536.0;
const float WATER_SWELL_FREQ_SCALE = 0.05;
const float WATER_ATTEN_START = 64.0;
const float WATER_ATTEN_END = 256.0;

// Preserve the snapped inner lattice and map the outer rings monotonically to
// the legacy fixed perimeter. Clamping translated vertices would truncate one side
// and collapse triangles on the other side as the eye moves across the region.
float mapWaterGridAxis(float localCoord, float origin) {
    if (localCoord < -WATER_ATTEN_END) {
        float t = (localCoord + WATER_GRID_RADIUS) / (WATER_GRID_RADIUS - WATER_ATTEN_END);
        return mix(WATER_BOUNDS_MIN, origin - WATER_ATTEN_END, t);
    }
    if (localCoord > WATER_ATTEN_END) {
        float t = (localCoord - WATER_ATTEN_END) / (WATER_GRID_RADIUS - WATER_ATTEN_END);
        return mix(origin + WATER_ATTEN_END, WATER_BOUNDS_MAX, t);
    }
    return localCoord + origin;
}

vec3 computeWaterVertexWorldPosition(vec2 localPos) {
    vec2 camXY = getWorldCameraPosition().xy;
    vec2 worldXY = localPos;
    if (materialParams.uWaterCameraFollow > 0.5) {
        vec2 snappedOrigin = floor(camXY / WATER_GRID_SNAP_STEP + 0.5) * WATER_GRID_SNAP_STEP;
        // Leave one snap step of outer span even when the camera is beyond the
        // region bounds, so every interval has a strictly positive scale.
        float outerMargin = WATER_ATTEN_END + WATER_GRID_SNAP_STEP;
        snappedOrigin = clamp(snappedOrigin, vec2(WATER_BOUNDS_MIN + outerMargin), vec2(WATER_BOUNDS_MAX - outerMargin));
        worldXY = vec2(mapWaterGridAxis(localPos.x, snappedOrigin.x), mapWaterGridAxis(localPos.y, snappedOrigin.y));
    }
    float z = materialParams.uWaterHeight;
    float dispScale = materialParams.uWaveDisplacementScale;
    if (dispScale > 0.0001) {
        float distFromCam = length(worldXY - camXY);
        float atten = 1.0 - smoothstep(WATER_ATTEN_START, WATER_ATTEN_END, distFromCam);
        if (atten > 0.0001) {
            vec4 frequency = materialParams.uFrequency * WATER_SWELL_FREQ_SCALE;
            vec4 phase = materialParams.uPhase;
            vec4 amplitude = materialParams.uAmplitude;
            float t = materialParams.uTime * materialParams.uDynamicWaves;
            float h = 0.0;
            h += amplitude.x * sin(dot(materialParams.uDirection01.xy, worldXY) * frequency.x + t * phase.x);
            h += amplitude.y * sin(dot(materialParams.uDirection01.zw, worldXY) * frequency.y + t * phase.y);
            h += amplitude.z * sin(dot(materialParams.uDirection23.xy, worldXY) * frequency.z + t * phase.z);
            h += amplitude.w * sin(dot(materialParams.uDirection23.zw, worldXY) * frequency.w + t * phase.w);
            z += h * dispScale * atten;
        }
    }
    return vec3(worldXY, z);
}
