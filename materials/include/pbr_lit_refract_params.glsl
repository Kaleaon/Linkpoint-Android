        { type : float,  name : uTransmission },
        { type : float,  name : uThickness },
        { type : float3, name : uAbsorption },
        { type : float,  name : uDispersion, default : 0.0 },
        // Channel-masked linear RG transmission/thickness map:
        // bit 0 (1.0) = R -> material.transmission, bit 1 (2.0) = G -> material.thickness.
        { type : float,  name : uUseTransmissionThicknessMap },
        { type : float,  name : uTransmissionThicknessChannelMask },
        { type : float4, name : uKhrTransmissionXform },
        { type : float2, name : uKhrTransmissionRotation, default : [1.0, 0.0] },
        { type : float4, name : uKhrThicknessXform },
        { type : float2, name : uKhrThicknessRotation, default : [1.0, 0.0] },
        { type : sampler2d, name : uTransmissionThicknessMap },
