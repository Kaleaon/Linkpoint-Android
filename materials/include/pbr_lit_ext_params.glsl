        { type : float4, name : uColor },
//!ifdef PBR_LIT_INSTANCED_TINT
        { type : float,  name : uUseInstanceColors, default : 0.0 },
        { type : float4[64], name : uInstanceColors },
//!endif
        { type : float,  name : uRoughness },
        { type : float,  name : uMetallic },
        { type : float3, name : uEmissive },
        { type : float,  name : uGlow },
        { type : float,  name : uEmissiveMask },
        { type : float,  name : uUseTexture },
        { type : float4, name : uUvXform },
        { type : float2, name : uRotation, default : [1.0, 0.0] },
        { type : float4, name : uKhrXform },
        { type : float2, name : uKhrRotation, default : [1.0, 0.0] },
        // Sampler 1/9: base color
        { type : sampler2d, name : uTexture },
        { type : float,  name : uUseNormalMap },
        { type : float,  name : uNormalScale },
        { type : float,  name : uLegacyNormalUv },
        { type : float4, name : uKhrNormalXform },
        { type : float2, name : uKhrNormalRotation, default : [1.0, 0.0] },
        // Sampler 2/9: base normal map
        { type : sampler2d, name : uNormalMap },
        { type : float,  name : uUseMetallicRoughnessMap },
        // Packed ORM occlusion only (0 = none, 1 = reuse mr.r from uMetallicRoughnessMap)
        { type : float,  name : uUseOcclusionMap },
        { type : float,  name : uOcclusionStrength },
        { type : float,  name : uLegacySpecularMode },
        { type : float3, name : uSpecColor },
        { type : float,  name : uSpecExp },
        { type : float,  name : uEnvIntensity },
        { type : float4, name : uKhrMrXform },
        { type : float2, name : uKhrMrRotation, default : [1.0, 0.0] },
        // Sampler 3/9: metallic-roughness (and packed ORM occlusion in R)
        { type : sampler2d, name : uMetallicRoughnessMap },
        { type : float,  name : uUseEmissiveMap },
        { type : float4, name : uKhrEmissiveXform },
        { type : float2, name : uKhrEmissiveRotation, default : [1.0, 0.0] },
        // Sampler 4/9: emissive map
        { type : sampler2d, name : uEmissiveMap },
        { type : float,  name : uIor },
        { type : float,  name : uSpecularFactor },
        { type : float3, name : uSpecularColorFactor },
        { type : float,  name : uUseSpecularMap },
        { type : float,  name : uSpecularChannelMask },
        { type : float4, name : uKhrSpecularXform },
        { type : float2, name : uKhrSpecularRotation, default : [1.0, 0.0] },
        // Sampler 5/9: KHR_materials_specular map
        { type : sampler2d, name : uSpecularMap },
        // KHR_materials_clearcoat (scalar + packed RG map + clearcoat normal map)
        { type : float,  name : uClearCoat },
        { type : float,  name : uClearCoatRoughness },
        { type : float,  name : uUseClearcoatMap },
        { type : float,  name : uClearcoatChannelMask },
        { type : float4, name : uKhrClearcoatXform },
        { type : float2, name : uKhrClearcoatRotation, default : [1.0, 0.0] },
        // Sampler 6/9: KHR_materials_clearcoat (R = factor, G = roughness)
        { type : sampler2d, name : uClearcoatMap },
        { type : float,  name : uUseClearcoatNormalMap },
        { type : float,  name : uClearcoatNormalScale },
        { type : float4, name : uKhrClearcoatNormalXform },
        { type : float2, name : uKhrClearcoatNormalRotation, default : [1.0, 0.0] },
        // Sampler 7/9: KHR_materials_clearcoat normal map
        { type : sampler2d, name : uClearcoatNormalMap },
        // KHR_materials_sheen (scalar + packed RGBA map: RGB sRGB color, A linear roughness)
        { type : float3, name : uSheenColor },
        { type : float,  name : uSheenRoughness },
        { type : float,  name : uUseSheenMap },
        { type : float,  name : uSheenChannelMask },
        { type : float4, name : uKhrSheenXform },
        { type : float2, name : uKhrSheenRotation, default : [1.0, 0.0] },
        // Sampler 8/9: KHR_materials_sheen map
        { type : sampler2d, name : uSheenMap },
        // KHR_materials_anisotropy (scalar + optional linear RG direction / B strength map)
        { type : float,  name : uAnisotropy },
        { type : float3, name : uAnisotropyDirection },
        // KHR_materials_iridescence (Filament 1.82.0 native iridescence inputs + optional linear
        // maps packed into uClearcoatMap: direct/RG8 uses R = factor, G = thickness; RGBA8
        // clearcoat+iridescence repack uses R = clearcoat, G = clearcoatRoughness, B = iridescence
        // factor, A = iridescence thickness; zero extra samplers).
        { type : float,  name : uIridescenceFactor, default : 0.0 },
        { type : float,  name : uIridescenceIor, default : 1.3 },
        { type : float,  name : uIridescenceThickness, default : 400.0 },
        { type : float,  name : uIridescenceThicknessMin, default : 100.0 },
        { type : float,  name : uIridescenceChannelMask, default : 0.0 },
        { type : float4, name : uKhrIridescenceXform },
        { type : float2, name : uKhrIridescenceRotation, default : [1.0, 0.0] },
        // KHR_materials_diffuse_transmission (Filament 1.82.0 lit shading model native
        // diffuseTransmission / diffuseTransmissionColor + optional factor/color maps sharing
        // uSheenMap: bit 0 = linear A factor, bit 1 = sRGB RGB color; zero extra samplers).
        { type : float,  name : uDiffuseTransmissionFactor, default : 0.0 },
        { type : float3, name : uDiffuseTransmissionColor },
        { type : float,  name : uDiffuseTransmissionChannelMask, default : 0.0 },
        { type : float4, name : uKhrDiffuseTransmissionXform },
        { type : float2, name : uKhrDiffuseTransmissionRotation, default : [1.0, 0.0] },
//!ifdef PBR_LIT_EXT_FEATURE_LEVEL_2
//!define PBR_LIT_EXT_HAS_ANISOTROPY_MAP
//!endif
//!ifdef PBR_LIT_EXT_FEATURE_LEVEL_3
//!define PBR_LIT_EXT_HAS_ANISOTROPY_MAP
//!endif
//!ifndef PBR_LIT_EXT_LOCAL_PROBE
//!ifndef PBR_LIT_EXT_PROJECTOR
//!define PBR_LIT_EXT_HAS_ANISOTROPY_MAP
//!endif
//!endif
//!ifdef PBR_LIT_EXT_HAS_ANISOTROPY_MAP
        { type : float,  name : uUseAnisotropyMap },
        { type : float4, name : uKhrAnisotropyXform },
        { type : float2, name : uKhrAnisotropyRotation, default : [1.0, 0.0] },
        // Sampler 9/9 on FL1 (or alongside uLocalProbeMap + uProjMap on FL2): KHR_materials_anisotropy map
        { type : sampler2d, name : uAnisotropyMap },
//!endif
//!ifdef PBR_LIT_EXT_LOCAL_PROBE
        // Oriented local reflection probe parallax (box or sphere/ellipsoid; replaces uAnisotropyMap to stay within 9 FL1 samplers):
        // uLocalProbeParams = (maxMipLevel, iblIntensity, isSphere, 0), where
        // isSphere > 0.5 selects spherical/ellipsoidal radial falloff and ray-ellipsoid parallax.
        { type : float,  name : uLocalProbeWeight },
        { type : float3, name : uLocalProbeCenter, precision : high },
        { type : float3, name : uLocalProbeAxisX },
        { type : float3, name : uLocalProbeAxisY },
        { type : float3, name : uLocalProbeAxisZ },
        { type : float3, name : uLocalProbeHalfExtents },
        { type : float4, name : uLocalProbeParams },
        // Sampler 9/9: local reflection probe cubemap (stays within Filament FL1 9-sampler cap)
        { type : samplerCubemap, name : uLocalProbeMap },
        // 2-band diffuse spherical harmonics irradiance (L00, L1-1, L10, L11)
        { type : float3, name : uIblDiffuseSh0 },
        { type : float3, name : uIblDiffuseSh1 },
        { type : float3, name : uIblDiffuseSh2 },
        { type : float3, name : uIblDiffuseSh3 },
//!endif
        // Spot-light projectors (up to 2 slots; prim_lit_ext_proj* binds the 2-slot gobo
        // atlas on sampler 9/9 uProjMap in place of uAnisotropyMap, while prim_lit_ext*
        // and prim_lit_ext_probe* evaluate untextured cones with zero added samplers).
        { type : float,  name : uUseProjector, default : 0.0 },
        { type : float3, name : uProjOrigin, precision : high },
        { type : float3, name : uProjAxis },
        { type : float3, name : uProjRight },
        { type : float3, name : uProjUp },
        { type : float,  name : uProjTanHalfFov },
        { type : float,  name : uProjAspect },
        { type : float,  name : uProjNear },
        { type : float,  name : uProjRange },
        { type : float,  name : uProjFocus },
        { type : float,  name : uProjAmbiance },
        { type : float,  name : uProjLod },
        { type : float3, name : uProjColor },
        { type : float,  name : uProjFalloff },
        { type : float,  name : uProjSize },
        { type : float3, name : uProjCenter, precision : high },
        { type : float,  name : uProjShadow, default : 1.0 },
//!ifndef PBR_PROJECTOR_NO_SHADOW_MAP
        { type : float,  name : uUseProjShadowMap },
        { type : float4, name : uProjShadowTexelSize, precision : high },
        { type : mat4,   name : uProjLightSpaceMatrix, precision : high },
        { type : mat4,   name : uProjLightSpaceMatrix1, precision : high },
        { type : sampler2d, name : uProjShadowMap, precision : high },
//!endif
//!ifdef PBR_LIT_EXT_PROJECTOR
        // Sampler 9/9: 2-slot projector gobo atlas (replaces uAnisotropyMap to stay within 9 FL1 samplers)
        { type : sampler2d, name : uProjMap },
        { type : float4, name : uProjUvRect0 },
        { type : float4, name : uProjUvRect1 },
//!endif
        { type : float,  name : uUseProjector1, default : 0.0 },
        { type : float3, name : uProjOrigin1, precision : high },
        { type : float3, name : uProjAxis1 },
        { type : float3, name : uProjRight1 },
        { type : float3, name : uProjUp1 },
        { type : float,  name : uProjTanHalfFov1 },
        { type : float,  name : uProjAspect1 },
        { type : float,  name : uProjNear1 },
        { type : float,  name : uProjRange1 },
        { type : float,  name : uProjFocus1 },
        { type : float,  name : uProjAmbiance1 },
        { type : float,  name : uProjLod1 },
        { type : float3, name : uProjColor1 },
        { type : float,  name : uProjFalloff1 },
        { type : float,  name : uProjSize1 },
        { type : float3, name : uProjCenter1, precision : high },
        // Analytic amblit term (zero extra samplers)
        { type : float,  name : uAmblitGrey },
        { type : float3, name : uAmblitLightDir },
        { type : float,  name : uAmblitWeight }
