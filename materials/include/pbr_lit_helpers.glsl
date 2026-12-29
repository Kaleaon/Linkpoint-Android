    // Second Life TextureEntry transform: rotate about the face centre (0.5, 0.5),
    // scale by repeat, then add offset (identical to prim.mat).
    vec2 teUv(vec2 uv, vec2 repeat, vec2 offset, float rotation) {
        vec2 centered = uv - vec2(0.5);
        float cs = cos(rotation);
        float sn = sin(rotation);
        return vec2(centered.x * cs - centered.y * sn, centered.x * sn + centered.y * cs) * repeat + vec2(0.5) + offset;
    }

    // One slot's KHR_texture_transform (glTF convention: scale, then rotate,
    // then offset), applied after the TE transform — the same stage the
    // base-colour KHR transform uses, factored out so all four channels share it.
    vec2 khrUv(vec2 uv, vec4 xform, float rotation) {
        vec2 kuv = uv * xform.zw;
        float kcs = cos(rotation);
        float ksn = sin(rotation);
        return vec2(kuv.x * kcs + kuv.y * ksn, -kuv.x * ksn + kuv.y * kcs) + xform.xy;
    }

    // Analytic thin-film interference spectral sensitivity (Belcour & Barla 2017 / glTF 2.0
    // KHR_materials_iridescence), parameterized in micrometers (opdUm = opdNm * 0.001) so
    // all constants remain O(0.1..15.0) and safe under mobile FP16/mediump precision.
    vec3 evalIridescenceSensitivity(float opdUm, vec3 shift) {
        vec3 amp = vec3(0.84658, 1.00022, 1.00112);
        vec3 freq = vec3(10.562034, 11.280202, 13.875786);
        vec3 decay = vec3(0.170855, 0.367331, 0.261035);
        float opdSq = opdUm * opdUm;
        vec3 xyz = amp * cos(freq * opdUm + shift) * exp(-decay * opdSq);
        xyz.x += 0.15387 * cos(14.073707 * opdUm + shift.x) * exp(-0.178766 * opdSq);
        mat3 xyzToRec709 = mat3(
             3.2404542, -0.9692660,  0.0556434,
            -1.5371385,  1.8760108, -0.2040259,
            -0.4985314,  0.0415560,  1.0572252
        );
        return xyzToRec709 * xyz;
    }

    // Zero-sampler analytic thin-film Fresnel reflectance (Airy summation, m = 1..2) for
    // KHR_materials_iridescence over a dielectric substrate with index of refraction baseIor.
    vec3 evalThinFilmIridescenceFresnel(float iridescenceIor, float thicknessNm, float baseIor, float cosTheta1) {
        float filmIor = max(iridescenceIor, 1.0);
        float sinTheta2Sq = (1.0 - cosTheta1 * cosTheta1) / (filmIor * filmIor);
        float cosTheta2Sq = 1.0 - sinTheta2Sq;
        if (cosTheta2Sq <= 0.0) {
            return vec3(1.0);
        }
        float cosTheta2 = sqrt(cosTheta2Sq);
        float opdUm = 2.0 * filmIor * thicknessNm * cosTheta2 * 0.001;

        float r12Base = (filmIor - 1.0) / (filmIor + 1.0);
        float f0_12 = r12Base * r12Base;
        float t1 = 1.0 - cosTheta1;
        float t1_2 = t1 * t1;
        float R12 = f0_12 + (1.0 - f0_12) * (t1_2 * t1_2 * t1);

        float r23Base = (baseIor - filmIor) / (baseIor + filmIor);
        float f0_23 = r23Base * r23Base;
        float t2 = 1.0 - cosTheta2;
        float t2_2 = t2 * t2;
        float R23 = f0_23 + (1.0 - f0_23) * (t2_2 * t2_2 * t2);

        float R123 = clamp(R12 * R23, 1e-5, 0.9999);
        float r123 = sqrt(R123);
        float Rs = (1.0 - R12) * (1.0 - R12) * R23 / (1.0 - R123);
        vec3 I = vec3(R12 + Rs);

        float phi2 = 3.14159265 + ((baseIor > filmIor) ? 3.14159265 : 0.0);
        float Cm = Rs - (1.0 - R12);
        Cm *= r123;
        I += Cm * (2.0 * evalIridescenceSensitivity(opdUm, vec3(phi2)));
        Cm *= r123;
        I += Cm * (2.0 * evalIridescenceSensitivity(2.0 * opdUm, vec3(2.0 * phi2)));
        return clamp(I, vec3(0.0), vec3(1.0));
    }
