    // One slot's KHR_texture_transform (glTF convention: scale, then rotate,
    // then offset), applied after the TE transform — the same stage the
    // base-colour KHR transform uses, factored out so all four channels share it.
    vec2 khrUv(vec2 uv, vec4 xform, float rotation) {
        vec2 kuv = uv * xform.zw;
        float kcs = cos(rotation);
        float ksn = sin(rotation);
        return vec2(kuv.x * kcs - kuv.y * ksn, kuv.x * ksn + kuv.y * kcs) + xform.xy;
    }

    // sRGB→linear EOTF (design §6, sRGB bullet; pinned srgbF.glsl:26-42,
    // the standard sRGB curve: /12.92 below 0.04045, pow((c+0.055)/1.055, 2.4)
    // above). Applied to the base-colour and emissive samples only — the
    // viewer decodes those two in-shader (pbropaqueF.glsl:72-73, :103-104)
    // and uploads every PBR texture linear.
    vec3 srgbToLinear(vec3 c) {
        vec3 low = c / vec3(12.92);
        vec3 high = pow((c + vec3(0.055)) / vec3(1.055), vec3(2.4));
        return mix(high, low, lessThanEqual(c, vec3(0.04045)));
    }
