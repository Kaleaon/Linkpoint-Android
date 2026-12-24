        vec3 worldNormal = getWorldNormalVector();
        vec3 postAdd = vec3(0.0);
        // Analytic amblit term (no spot-light projectors or local box-probe parallax
        // in the 9-sampler extended PBR variant; relies on global IBL and direct lights).
        float amblitDot = min(abs(dot(worldNormal, materialParams.uAmblitLightDir)), 1.0) * 0.5;
        float amblitFactor = 1.0 - amblitDot * amblitDot;
        vec3 amblitTerm = materialParams.uAmblitGrey * amblitFactor * materialParams.uAmblitWeight
            * (material.baseColor.rgb / 3.14159265)
            * (1.0 - material.metallic) * material.ambientOcclusion;
        postAdd += amblitTerm;
