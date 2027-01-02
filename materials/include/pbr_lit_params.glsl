        { type : float4, name : uColor },
//!ifdef PBR_LIT_INSTANCED_TINT
        { type : float,  name : uUseInstanceColors, default : 0.0 },
        { type : float4[64], name : uInstanceColors },
//!endif
        { type : float,  name : uRoughness },
        { type : float,  name : uMetallic },
        { type : float3, name : uEmissive },
        // TE glow (design §6, E-5 emissive-alpha + PASS_GLOW, session 258;
        // pinned llvovolume.cpp:6940-6950): the per-face glow as an emissive
        // additive on lit faces, so the fragment exceeds 1.0 and the Filament
        // bloom threshold fires. Zero on non-glowing faces.
        { type : float,  name : uGlow },
        // Legacy RenderMaterials PRIM_ALPHA_MODE_EMISSIVE: when > 0.5, the diffuse
        // texture alpha channel drives an emissive additive (`c.rgb * tex.a`) while
        // the face remains opaque.
        { type : float,  name : uEmissiveMask },
        { type : float,  name : uUseTexture },
        { type : float4, name : uUvXform },
        { type : float2, name : uRotation, default : [1.0, 0.0] },
        // KHR_texture_transform for the material's base-colour texture (design §6,
        // step 4; pinned textureUtilV.glsl:51-73 — the TE matrix applies first, the
        // KHR transform second). Identity by default (offset 0,0 / scale 1,1 /
        // rotation 0), so faces without a material texture are unaffected. The
        // glTF KHR convention: scale, then rotate, then offset.
        { type : float4, name : uKhrXform },
        { type : float2, name : uKhrRotation, default : [1.0, 0.0] },
        { type : sampler2d, name : uTexture },
        // The other three PBR channels (design §6, step 5; pinned
        // llfetchedgltfmaterial.cpp bind + pbropaqueV.glsl: one KHR transform
        // uniform per channel, applied after the TE transform like the base
        // colour). Each sampler binds white when the material supplies no
        // texture for the slot, and its use-flag stays 0.
        { type : float,  name : uUseNormalMap },
        { type : float,  name : uNormalScale },
        { type : float,  name : uLegacyNormalUv },
        { type : float4, name : uKhrNormalXform },
        { type : float2, name : uKhrNormalRotation, default : [1.0, 0.0] },
        { type : sampler2d, name : uNormalMap },
        { type : float,  name : uUseMetallicRoughnessMap },
        { type : float,  name : uUseOcclusionMap },
        { type : float,  name : uOcclusionStrength },
        { type : float,  name : uLegacySpecularMode },
        { type : float3, name : uSpecColor },
        { type : float,  name : uSpecExp },
        { type : float,  name : uEnvIntensity },
        { type : float4, name : uKhrMrXform },
        { type : float2, name : uKhrMrRotation, default : [1.0, 0.0] },
        { type : sampler2d, name : uMetallicRoughnessMap },
        { type : float4, name : uKhrOcclusionXform },
        { type : float2, name : uKhrOcclusionRotation, default : [1.0, 0.0] },
        { type : sampler2d, name : uOcclusionMap },
        { type : float,  name : uUseEmissiveMap },
        { type : float4, name : uKhrEmissiveXform },
        { type : float2, name : uKhrEmissiveRotation, default : [1.0, 0.0] },
        { type : sampler2d, name : uEmissiveMap },
        // KHR_materials_ior and KHR_materials_specular (packed RGBA specular map
        // matching upstream Second Life PR #5536: RGB = sRGB specular color,
        // A = linear specular factor).
        // uUseSpecularMap: 0 = none, 1 = hardware-decoded SRGB8_A8, 2 = shader sRGB decode.
        // uSpecularChannelMask: bit 0 (1.0) = alpha -> specularFactor,
        // bit 1 (2.0) = RGB -> specularColorFactor, 3.0 = packed RGBA.
        { type : float,  name : uIor },
        { type : float,  name : uSpecularFactor },
        { type : float3, name : uSpecularColorFactor },
        { type : float,  name : uUseSpecularMap },
        { type : float,  name : uSpecularChannelMask },
        { type : float4, name : uKhrSpecularXform },
        { type : float2, name : uKhrSpecularRotation, default : [1.0, 0.0] },
        { type : sampler2d, name : uSpecularMap },
        // KHR_materials_clearcoat, KHR_materials_sheen, and KHR_materials_anisotropy scalar factors
        // (Filament 1.82.0 lit shading model native clearCoat/sheen/anisotropy lobes; zero extra samplers).
        { type : float,  name : uClearCoat },
        { type : float,  name : uClearCoatRoughness },
        { type : float3, name : uSheenColor },
        { type : float,  name : uSheenRoughness },
        { type : float,  name : uAnisotropy },
        { type : float3, name : uAnisotropyDirection },
        // KHR_materials_iridescence scalar parameters (zero-sampler analytic thin-film Fresnel shift).
        { type : float,  name : uIridescenceFactor, default : 0.0 },
        { type : float,  name : uIridescenceIor, default : 1.3 },
        { type : float,  name : uIridescenceThickness, default : 400.0 },
        // KHR_materials_diffuse_transmission scalar parameters (Filament 1.82.0 lit shading model
        // native diffuseTransmission / diffuseTransmissionColor; zero extra samplers).
        { type : float,  name : uDiffuseTransmissionFactor, default : 0.0 },
        { type : float3, name : uDiffuseTransmissionColor },
        // Spot-light projectors (design §6, E-3 material pass, session 246;
        // pinned spotLightF.glsl + deferredUtil.glsl at cf58687): up to 2
        // bound textured spotlights resolved by SpotProjector.kt, sharing one
        // 2-slot shadow atlas (uProjShadowMap).
        { type : float,  name : uUseProjector },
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
        // Shadow factor fallback for the diffuse term only (spotLightF:319
        // multiplies the diffuse by shadow; :330 leaves the ambiance
        // unshadowed). Used as 1.0 when uUseProjShadowMap is 0 (shadows
        // disabled or Battery Saver active). uUseProjShadowMap encodes the
        // number of active shadow atlas slots (0, 1, or 2); uProjShadowTexelSize
        // holds (1/atlasWidth, 1/atlasHeight, atlasWidth, atlasHeight).
        { type : float,  name : uProjShadow },
        { type : float,  name : uUseProjShadowMap },
        { type : float4, name : uProjShadowTexelSize, precision : high },
        { type : mat4,   name : uProjLightSpaceMatrix, precision : high },
        { type : mat4,   name : uProjLightSpaceMatrix1, precision : high },
        { type : sampler2d, name : uProjShadowMap, precision : high },
        { type : sampler2d, name : uProjMap },
        { type : float4, name : uProjUvRect0 },
        { type : float4, name : uProjUvRect1 },
        // Second bound textured spotlight projector (slot 1 in uProjShadowMap and
        // uProjMap 2-slot gobo atlas via uProjUvRect0/uProjUvRect1, preserving
        // Filament FL1 9-sampler budget alongside uSpecularMap).
        { type : float,  name : uUseProjector1 },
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
//!ifndef PBR_LIT_SKIP_LOCAL_BOX_PROBE
        // Oriented local reflection probe parallax (box-projected or ellipsoid-projected IBL):
        // uLocalProbeWeight > 0.001 enables local-probe sampling of
        // uLocalProbeMap using orthonormal local axes (uLocalProbeAxisX/Y/Z),
        // positive half-extents (uLocalProbeHalfExtents), world center
        // (uLocalProbeCenter), and uLocalProbeParams = (maxMipLevel, iblIntensity, isSphere, useNativeIbl),
        // where isSphere > 0.5 selects spherical/ellipsoidal radial falloff and ray-ellipsoid parallax,
        // and useNativeIbl > 0.5 skips postLightingColor replacement for settled camera probes.
        { type : float,  name : uLocalProbeWeight },
        { type : float3, name : uLocalProbeCenter, precision : high },
        { type : float3, name : uLocalProbeAxisX },
        { type : float3, name : uLocalProbeAxisY },
        { type : float3, name : uLocalProbeAxisZ },
        { type : float3, name : uLocalProbeHalfExtents },
        { type : float4, name : uLocalProbeParams },
        { type : samplerCubemap, name : uLocalProbeMap },
        // 2-band diffuse spherical harmonics irradiance (L00, L1-1, L10, L11) pre-multiplied
        // by active IndirectLight intensity * PI for restoring dielectric diffuse IBL when
        // material.ambientOcclusion suppresses Filament's infinite-distance IBL.
        { type : float3, name : uIblDiffuseSh0 },
        { type : float3, name : uIblDiffuseSh1 },
        { type : float3, name : uIblDiffuseSh2 },
        { type : float3, name : uIblDiffuseSh3 },
//!endif
        // Analytic amblit term (design §6, E-6 remainder, session 262; pinned
        // softenLightF.glsl:174 + atmosphericsFuncs.glsl at cf58687): the
        // per-frame grey scalar (uAmblitGrey), the light direction for the
        // per-fragment normal factor (uAmblitLightDir), and the precomputed
        // mix weight (uAmblitWeight = 1 - s, 0 at the default probe scale).
        { type : float,  name : uAmblitGrey },
        { type : float3, name : uAmblitLightDir },
        { type : float,  name : uAmblitWeight }
