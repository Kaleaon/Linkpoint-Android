//!include pbr_water_fog_common.glsl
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
