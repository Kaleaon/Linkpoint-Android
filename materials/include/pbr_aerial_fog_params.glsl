        // Above-water Z-up aerial perspective (exponential height falloff,
        // distance attenuation, and directional sun/moon Mie in-scattering).
        // Zero additional samplers; eye position is read via getWorldCameraPosition().
        // uAerialFogParams = (density, heightFalloff, startDistance, maxOpacity).
        // uAerialFogColor and uAerialFogInscatterColor are pre-linearized on the CPU.
        { type : float4, name : uAerialFogParams },
        { type : float3, name : uAerialFogColor },
        { type : float3, name : uAerialFogInscatterColor },
        // uAerialFogLightDirPower = (lightDir.x, lightDir.y, lightDir.z, inscatterPower).
        { type : float4, name : uAerialFogLightDirPower },
