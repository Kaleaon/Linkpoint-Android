            float fogFactor = 0.0;
            vec3 fogColor = vec3(0.0);
            float aerialDensity = materialParams.uAerialFogParams.x;
            if (aerialDensity > 1e-5) {
                highp vec3 aerialEyePos = getWorldCameraPosition();
                highp vec3 aerialDelta = fragPos - aerialEyePos;
                highp float aerialDist = length(aerialDelta);
                vec3 aerialViewDir = aerialDelta / max(aerialDist, 1e-5);
                highp float airStartZ = max(aerialEyePos.z, materialParams.uWaterHeight);
                highp float tWater = aerialEyePos.z < materialParams.uWaterHeight
                    ? clamp((materialParams.uWaterHeight - aerialEyePos.z) / max(fragPos.z - aerialEyePos.z, 1e-5), 0.0, 1.0)
                    : 0.0;
                highp float airDist = aerialDist * (1.0 - tWater);
                highp float aerialFalloff = max(materialParams.uAerialFogParams.y, 0.0);
                highp float aerialAvgAlt = max(0.5 * (airStartZ + fragPos.z) - materialParams.uWaterHeight, 0.0);
                highp float aerialHeightAtten = exp(-aerialAvgAlt * aerialFalloff);
                highp float aerialEffDist = max(airDist - materialParams.uAerialFogParams.z, 0.0);
                float aerialMaxOpacity = clamp(materialParams.uAerialFogParams.w, 0.0, 1.0);
                highp float aerialOpticalDepth = (aerialHeightAtten > 1e-6 && aerialEffDist > 0.0)
                    ? min(aerialEffDist, 65536.0) * aerialDensity * aerialHeightAtten
                    : 0.0;
                fogFactor = clamp(1.0 - exp(-aerialOpticalDepth), 0.0, aerialMaxOpacity);
                vec3 aerialLightDir = materialParams.uAerialFogLightDirPower.xyz;
                float aerialInscatterPower = max(materialParams.uAerialFogLightDirPower.w, 1.0);
                float aerialSunDot = max(dot(aerialViewDir, aerialLightDir), 0.0);
                float aerialSunScatter = pow(aerialSunDot, aerialInscatterPower) * 0.35;
                fogColor = mix(materialParams.uAerialFogColor, materialParams.uAerialFogInscatterColor, clamp(aerialSunScatter, 0.0, 0.65));
            }
