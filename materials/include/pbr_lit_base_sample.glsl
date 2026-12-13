        // Texture-entry transform: rotate about the face centre, repeat, then offset
        // (identical to prim.mat, so a face looks the same whichever path serves it).
        vec2 uv = getUV0() - vec2(0.5);
        float cs = cos(materialParams.uRotation);
        float sn = sin(materialParams.uRotation);
        uv = vec2(uv.x * cs - uv.y * sn, uv.x * sn + uv.y * cs) * materialParams.uUvXform.xy + vec2(0.5) + materialParams.uUvXform.zw;
        // Material KHR_texture_transform, applied after the TE transform (design §6,
        // step 4; pinned textureUtilV.glsl — TE matrix first, KHR second). Identity
        // when no material texture supplies one.
        vec2 baseUv = khrUv(uv, materialParams.uKhrXform, materialParams.uKhrRotation);
        vec4 tex = texture(materialParams_uTexture, baseUv);
        // sRGB decode (design §6, sRGB bullet; pinned pbropaqueF.glsl:72-73):
        // the diffuse texture is uploaded linear and the shader decodes RGB only;
        // alpha stays as-is (the viewer's discard tests basecolor.a after decode).
        tex.rgb = srgbToLinear(tex.rgb);
        vec4 base = materialParams.uUseTexture > 0.5 ? tex : vec4(1.0);
        vec4 c = base * materialParams.uColor;
