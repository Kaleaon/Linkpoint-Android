    // Second Life TextureEntry transform: rotate about the face centre (0.5, 0.5),
    // scale by repeat, then add offset (identical to prim.mat).
    // rot = vec2(cos(angle), sin(angle)) precomputed on the CPU.
    vec2 teUv(vec2 uv, vec2 repeat, vec2 offset, vec2 rot) {
        vec2 centered = uv - vec2(0.5);
        return vec2(centered.x * rot.x - centered.y * rot.y, centered.x * rot.y + centered.y * rot.x) * repeat + vec2(0.5) + offset;
    }

    // One slot's KHR_texture_transform (glTF convention: scale, then rotate,
    // then offset), applied after the TE transform — the same stage the
    // base-colour KHR transform uses, factored out so all four channels share it.
    // rot = vec2(cos(angle), sin(angle)) precomputed on the CPU.
    vec2 khrUv(vec2 uv, vec4 xform, vec2 rot) {
        vec2 kuv = uv * xform.zw;
        return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;
    }
