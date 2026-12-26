            vec3 eyePos = getWorldCameraPosition();
            vec3 view = normalize(fragPos - eyePos);
            float es = -view.z;
            float e0 = max(materialParams.uWaterHeight - eyePos.z, 0.0);
            // Ray–plane entry: the intersection when the eye is above, the eye
            // itself when below (waterFogF.glsl:91). The denominator is clamped
            // so the below-eye branch — where t is discarded by the mix — can
            // never divide by zero.
            float t = (materialParams.uWaterHeight - eyePos.z) / min(view.z, -1e-6);
            vec3 int_v = mix(eyePos + view * t, eyePos, step(eyePos.z, materialParams.uWaterHeight));
            float depth = length(fragPos - int_v);
            float l = max(depth, 0.1);
            float kd = materialParams.uWaterFogDensity;
            float ks = materialParams.uWaterFogKS;
            float t1 = -kd * pow(0.98, ks * e0);
            float t2 = kd + ks * es;
            float t3 = pow(0.98, t2 * l) - 1.0;
            float inscatter = abs(t2) < 1e-4 ? t1 * l * log(0.98) : t1 / t2 * t3;
            float L = pow(clamp(inscatter, 0.0, 1.0), 1.0 / 1.7);
//!ifdef PBR_WATER_FOG_UNLIT
            // Legacy scalar transmittance for unlit prims and particles; these blend paths
            // apply D directly and do not multiply by spectralTint.
            float D = pow(0.98, l * kd);
//!endif
//!ifndef PBR_WATER_FOG_UNLIT
            // Beer-Lambert RGB spectral absorption: red attenuates faster than green,
            // and green faster than blue (green matches legacy -log(0.98) ~= 0.0202).
            vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));
            float D = max(beerTrans.r, max(beerTrans.g, beerTrans.b));
            vec3 spectralTint = beerTrans / max(D, 1e-4);
            if (materialParams.uUnderwaterCausticsStrength > 0.001) {
                float submergedDepth = max(materialParams.uWaterHeight - fragPos.z, 0.0);
#ifdef PBR_WATER_FOG_DEFAULT_LIGHT_DIR
                vec3 causticLightDir = vec3(0.0, 0.0, 1.0);
#else
                vec3 causticLightDir = materialParams.uAmblitLightDir;
#endif
                float ndlCaustic = max(dot(getWorldNormalVector(), causticLightDir), 0.0);
                if (submergedDepth > 0.0 && ndlCaustic > 0.0) {
                    float shoreFade = smoothstep(0.0, 0.35, submergedDepth);
                    float depthAtten = exp(-submergedDepth * (0.14 + kd * 0.08));
                    vec2 projXY = fragPos.xy - causticLightDir.xy * (submergedDepth * 0.35);
                    float ct = materialParams.uUnderwaterCausticsTime * 1.15;
                    vec2 p1 = projXY * 0.65 + vec2(ct * 0.70, -ct * 0.55);
                    vec2 p2 = vec2(projXY.x * 0.48 - projXY.y * 0.52, projXY.x * 0.52 + projXY.y * 0.48) + vec2(-ct * 0.60, ct * 0.80);
                    float c1 = 0.5 + 0.5 * sin(p1.x + sin(p1.y * 1.3 + ct * 0.4)) * sin(p1.y - sin(p1.x * 1.1 - ct * 0.3));
                    float c2 = 0.5 + 0.5 * sin(p2.x - sin(p2.y * 1.2 - ct * 0.5)) * sin(p2.y + sin(p2.x * 1.4 + ct * 0.35));
                    float causticPattern = c1 * c2;
                    float causticIntensity = causticPattern * causticPattern * 2.2
                        * shoreFade * depthAtten * ndlCaustic * materialParams.uUnderwaterCausticsStrength;
                    postAdd += materialParams.uUnderwaterCausticsColor * material.baseColor.rgb * causticIntensity;
                }
            }
            material.baseColor.rgb *= spectralTint;
            material.emissive.rgb *= spectralTint;
            postAdd *= spectralTint;
//!endif
