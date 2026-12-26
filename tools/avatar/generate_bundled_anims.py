#!/usr/bin/env python3
"""Clean-room MIT-licensed procedural generator for Second Life built-in `.anim` clips.

Preserves all existing bundled `.anim` entries (locomotion, posture, typing, presence)
from `core/src/main/resources/avatar/anims.pack` and synthesizes valid Second Life v1.0
U16-quantized `.anim` keyframe clips for canonical built-in dances (`dance1`..`dance8`),
social Library gestures, expressive body animations, and remaining viewer-local body
animations defined in `BundledAnims.MANIFEST`.

Coordinate convention matches `AvatarRig` (+X forward, +Y left, +Z up).
"""

from __future__ import annotations

import argparse
import math
import struct
import tempfile
from pathlib import Path
from typing import Callable

from pack_bundled_anims import DEFAULT_PACK_PATH, pack, unpack

# Existing 27 locomotion/posture/typing/presence entries preserved verbatim from anims.pack.
PRESERVED_ENTRIES = frozenset({
    "away.anim",
    "busy.anim",
    "crouch.anim",
    "crouchwalk.anim",
    "falldown.anim",
    "fly.anim",
    "flyslow.anim",
    "hover.anim",
    "hover_down.anim",
    "hover_up.anim",
    "jump.anim",
    "land.anim",
    "pre_jump.anim",
    "run.anim",
    "sit.anim",
    "sit_ground.anim",
    "soft_land.anim",
    "stand.anim",
    "stand_1.anim",
    "stand_2.anim",
    "stand_3.anim",
    "stand_4.anim",
    "standup.anim",
    "turn_left.anim",
    "turn_right.anim",
    "type.anim",
    "walk.anim",
})


def euler_xyz_to_quat(rx: float, ry: float, rz: float) -> tuple[float, float, float, float]:
    """Convert XYZ Euler angles (radians) to a unit quaternion with w >= 0."""
    hx, hy, hz = rx * 0.5, ry * 0.5, rz * 0.5
    cx, sx = math.cos(hx), math.sin(hx)
    cy, sy = math.cos(hy), math.sin(hy)
    cz, sz = math.cos(hz), math.sin(hz)
    qx = sx * cy * cz + cx * sy * sz
    qy = cx * sy * cz - sx * cy * sz
    qz = cx * cy * sz + sx * sy * cz
    qw = cx * cy * cz - sx * sy * sz
    norm = math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
    if norm > 1e-8:
        qx, qy, qz, qw = qx / norm, qy / norm, qz / norm, qw / norm
    else:
        qx, qy, qz, qw = 0.0, 0.0, 0.0, 1.0
    if qw < 0.0:
        qx, qy, qz, qw = -qx, -qy, -qz, -qw
    return qx, qy, qz, qw


def quantize_u16(val: float, lo: float, hi: float) -> int:
    clamped = max(lo, min(hi, val))
    return int(round(((clamped - lo) / (hi - lo)) * 65535.0))


def encode_anim_v1(
    *,
    duration: float,
    joints_fn: dict[str, Callable[[float], tuple[float, float, float]]],
    base_priority: int = 3,
    emote_name: str = "",
    loop: bool = False,
    ease_in: float = 0.25,
    ease_out: float = 0.25,
    hand_pose: int = 0,
    num_keys: int = 9,
    pos_fn: dict[str, Callable[[float], tuple[float, float, float]]] | None = None,
) -> bytes:
    """Encode a Second Life v1.0 U16-quantized `.anim` binary asset."""
    out = bytearray()
    out += struct.pack("<HHif", 1, 0, base_priority, duration)
    out += emote_name.encode("ascii") + b"\x00"
    out += struct.pack(
        "<ffiffII",
        0.0,
        duration,
        1 if loop else 0,
        ease_in,
        ease_out,
        hand_pose,
        len(joints_fn),
    )

    pos_map = pos_fn or {}
    for joint_name in sorted(joints_fn.keys()):
        rot_cb = joints_fn[joint_name]
        out += joint_name.encode("ascii") + b"\x00"
        out += struct.pack("<iI", base_priority, num_keys)
        for k in range(num_keys):
            frac = k / float(num_keys - 1) if num_keys > 1 else 0.0
            rx, ry, rz = rot_cb(frac)
            qx, qy, qz, _ = euler_xyz_to_quat(rx, ry, rz)
            tu16 = quantize_u16(frac, 0.0, 1.0)
            xu16 = quantize_u16(qx, -1.0, 1.0)
            yu16 = quantize_u16(qy, -1.0, 1.0)
            zu16 = quantize_u16(qz, -1.0, 1.0)
            out += struct.pack("<HHHH", tu16, xu16, yu16, zu16)

        if joint_name in pos_map:
            p_cb = pos_map[joint_name]
            out += struct.pack("<I", num_keys)
            for k in range(num_keys):
                frac = k / float(num_keys - 1) if num_keys > 1 else 0.0
                px, py, pz = p_cb(frac)
                tu16 = quantize_u16(frac, 0.0, 1.0)
                xu16 = quantize_u16(px, -5.0, 5.0)
                yu16 = quantize_u16(py, -5.0, 5.0)
                zu16 = quantize_u16(pz, -5.0, 5.0)
                out += struct.pack("<HHHH", tu16, xu16, yu16, zu16)
        else:
            out += struct.pack("<I", 0)

    # Zero constraints
    out += struct.pack("<I", 0)
    return bytes(out)


def bell(u: float) -> float:
    """Smooth 0 -> 1 -> 0 envelope on [0, 1]."""
    return math.sin(math.pi * u)


def hold_envelope(u: float, attack: float = 0.2, release: float = 0.8) -> float:
    """Smooth ramp-up, hold, ramp-down envelope on [0, 1]."""
    if u < attack:
        return 0.5 - 0.5 * math.cos(math.pi * (u / attack))
    if u > release:
        return 0.5 - 0.5 * math.cos(math.pi * ((1.0 - u) / (1.0 - release)))
    return 1.0


def build_dance(
    *,
    duration: float,
    hip_sway: float,
    hip_twist: float,
    chest_groove: float,
    arm_lift_l: float,
    arm_lift_r: float,
    arm_phase: float,
    knee_bounce: float,
    head_bob: float,
    beats: int = 2,
) -> bytes:
    """Build a looping full-body rhythmic dance clip."""
    tau = 2.0 * math.pi * beats
    return encode_anim_v1(
        duration=duration,
        base_priority=3,
        loop=True,
        num_keys=13,
        joints_fn={
            "mPelvis": lambda u: (
                hip_sway * math.sin(tau * u),
                0.08 * math.sin(2.0 * tau * u),
                hip_twist * math.cos(tau * u),
            ),
            "mTorso": lambda u: (
                -0.6 * hip_sway * math.sin(tau * u),
                chest_groove * math.sin(2.0 * tau * u),
                -0.5 * hip_twist * math.cos(tau * u),
            ),
            "mChest": lambda u: (
                0.5 * hip_sway * math.sin(tau * u + 0.4),
                chest_groove * math.cos(tau * u),
                0.7 * hip_twist * math.sin(tau * u),
            ),
            "mHead": lambda u: (
                0.10 * math.sin(tau * u),
                head_bob * math.sin(2.0 * tau * u),
                0.12 * math.cos(tau * u),
            ),
            "mCollarLeft": lambda u: (-0.08, 0.0, 0.06 * math.sin(tau * u)),
            "mCollarRight": lambda u: (0.08, 0.0, -0.06 * math.sin(tau * u)),
            "mShoulderLeft": lambda u: (
                arm_lift_l + 0.35 * math.sin(tau * u),
                0.25 * math.cos(tau * u),
                0.30 * math.sin(tau * u + arm_phase),
            ),
            "mShoulderRight": lambda u: (
                -(arm_lift_r + 0.35 * math.sin(tau * u + arm_phase)),
                0.25 * math.cos(tau * u + arm_phase),
                -0.30 * math.sin(tau * u),
            ),
            "mElbowLeft": lambda u: (
                -0.10,
                -0.65 - 0.25 * math.sin(tau * u),
                0.20,
            ),
            "mElbowRight": lambda u: (
                0.10,
                -0.65 - 0.25 * math.sin(tau * u + arm_phase),
                -0.20,
            ),
            "mWristLeft": lambda u: (0.0, 0.20 * math.sin(2.0 * tau * u), 0.15 * math.cos(tau * u)),
            "mWristRight": lambda u: (0.0, 0.20 * math.sin(2.0 * tau * u + arm_phase), -0.15 * math.cos(tau * u)),
            "mHipLeft": lambda u: (0.06 * math.sin(tau * u), -knee_bounce * (0.5 + 0.5 * math.sin(2.0 * tau * u)), 0.0),
            "mHipRight": lambda u: (-0.06 * math.sin(tau * u), -knee_bounce * (0.5 - 0.5 * math.sin(2.0 * tau * u)), 0.0),
            "mKneeLeft": lambda u: (0.0, 1.6 * knee_bounce * (0.5 + 0.5 * math.sin(2.0 * tau * u)), 0.0),
            "mKneeRight": lambda u: (0.0, 1.6 * knee_bounce * (0.5 - 0.5 * math.sin(2.0 * tau * u)), 0.0),
        },
        pos_fn={
            "mPelvis": lambda u: (0.0, 0.04 * math.sin(tau * u), -0.04 * (0.5 + 0.5 * math.cos(2.0 * tau * u))),
        },
    )


def generate_new_anims() -> dict[str, bytes]:
    """Return a deterministic mapping of filename -> encoded v1.0 `.anim` bytes."""
    anims: dict[str, bytes] = {}

    # --- Dances 1..8 (ANIM_AGENT_DANCE1 .. ANIM_AGENT_DANCE8) ---
    anims["dance1.anim"] = build_dance(
        duration=3.2, hip_sway=0.18, hip_twist=0.22, chest_groove=0.10,
        arm_lift_l=0.45, arm_lift_r=0.45, arm_phase=math.pi, knee_bounce=0.20, head_bob=0.10, beats=2,
    )
    anims["dance2.anim"] = build_dance(
        duration=2.8, hip_sway=0.24, hip_twist=0.30, chest_groove=0.14,
        arm_lift_l=0.75, arm_lift_r=0.55, arm_phase=math.pi * 0.5, knee_bounce=0.26, head_bob=0.14, beats=2,
    )
    anims["dance3.anim"] = build_dance(
        duration=3.6, hip_sway=0.15, hip_twist=0.35, chest_groove=0.12,
        arm_lift_l=0.95, arm_lift_r=0.95, arm_phase=0.0, knee_bounce=0.18, head_bob=0.08, beats=2,
    )
    anims["dance4.anim"] = build_dance(
        duration=2.4, hip_sway=0.28, hip_twist=0.20, chest_groove=0.16,
        arm_lift_l=0.60, arm_lift_r=0.80, arm_phase=math.pi, knee_bounce=0.32, head_bob=0.18, beats=2,
    )
    anims["dance5.anim"] = build_dance(
        duration=3.0, hip_sway=0.20, hip_twist=0.40, chest_groove=0.12,
        arm_lift_l=0.35, arm_lift_r=0.90, arm_phase=math.pi * 0.75, knee_bounce=0.22, head_bob=0.12, beats=2,
    )
    anims["dance6.anim"] = build_dance(
        duration=3.4, hip_sway=0.22, hip_twist=0.28, chest_groove=0.18,
        arm_lift_l=1.10, arm_lift_r=1.10, arm_phase=math.pi, knee_bounce=0.24, head_bob=0.12, beats=2,
    )
    anims["dance7.anim"] = build_dance(
        duration=2.6, hip_sway=0.30, hip_twist=0.32, chest_groove=0.15,
        arm_lift_l=0.50, arm_lift_r=0.50, arm_phase=math.pi * 0.5, knee_bounce=0.28, head_bob=0.16, beats=2,
    )
    anims["dance8.anim"] = build_dance(
        duration=4.0, hip_sway=0.16, hip_twist=0.25, chest_groove=0.12,
        arm_lift_l=0.70, arm_lift_r=0.70, arm_phase=math.pi * 0.25, knee_bounce=0.16, head_bob=0.10, beats=3,
    )

    # --- Core Social Library Gestures ---
    # Hello / Wave (right arm raised, forearm waving side to side)
    anims["hello.anim"] = encode_anim_v1(
        duration=2.4,
        emote_name="express_smile",
        hand_pose=13,  # palm_r
        joints_fn={
            "mTorso": lambda u: (-0.06 * hold_envelope(u), 0.0, 0.08 * hold_envelope(u)),
            "mHead": lambda u: (0.08 * hold_envelope(u), -0.05 * hold_envelope(u), 0.0),
            "mCollarRight": lambda u: (0.18 * hold_envelope(u), 0.0, 0.0),
            "mShoulderRight": lambda u: (-1.35 * hold_envelope(u), -0.20 * hold_envelope(u), 0.15 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.30 * math.sin(6.0 * math.pi * u) * hold_envelope(u), -0.95 * hold_envelope(u), 0.0),
            "mWristRight": lambda u: (0.25 * math.sin(6.0 * math.pi * u) * hold_envelope(u), 0.0, 0.0),
        },
    )

    # Clap (hands brought together in front of chest rhythmically)
    anims["clap.anim"] = encode_anim_v1(
        duration=2.4,
        emote_name="express_smile",
        num_keys=13,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.06 * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.0, 0.06 * math.sin(8.0 * math.pi * u) * hold_envelope(u), 0.0),
            "mShoulderLeft": lambda u: (0.35 * hold_envelope(u), -0.65 * hold_envelope(u), (0.45 - 0.18 * abs(math.sin(4.0 * math.pi * u))) * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.35 * hold_envelope(u), -0.65 * hold_envelope(u), (-0.45 + 0.18 * abs(math.sin(4.0 * math.pi * u))) * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -1.05 * hold_envelope(u), 0.35 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, -1.05 * hold_envelope(u), -0.35 * hold_envelope(u)),
        },
    )

    # Bow (polite forward torso/head bow)
    anims["bow.anim"] = encode_anim_v1(
        duration=2.6,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.45 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mChest": lambda u: (0.0, 0.35 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mHead": lambda u: (0.0, 0.25 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mShoulderLeft": lambda u: (0.15 * hold_envelope(u), 0.25 * hold_envelope(u), 0.20 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.15 * hold_envelope(u), 0.25 * hold_envelope(u), -0.20 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -0.45 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.45 * hold_envelope(u), 0.0),
        },
    )

    # Court bow (deeper theatrical bow with sweeping right arm)
    anims["courtbow.anim"] = encode_anim_v1(
        duration=3.2,
        joints_fn={
            "mPelvis": lambda u: (0.0, 0.15 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mTorso": lambda u: (0.0, 0.55 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mChest": lambda u: (0.0, 0.40 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mHead": lambda u: (0.0, 0.30 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mShoulderLeft": lambda u: (0.30 * hold_envelope(u), -0.40 * hold_envelope(u), 0.50 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.65 * hold_envelope(u), 0.30 * hold_envelope(u), -0.45 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -0.80 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.35 * hold_envelope(u), 0.0),
            "mHipLeft": lambda u: (0.0, -0.25 * hold_envelope(u), 0.0),
            "mKneeLeft": lambda u: (0.0, 0.35 * hold_envelope(u), 0.0),
        },
    )

    # Blow kiss (right hand to lips then extended outward)
    anims["blowkiss.anim"] = encode_anim_v1(
        duration=2.4,
        emote_name="express_kiss",
        hand_pose=13,
        joints_fn={
            "mHead": lambda u: (0.06 * bell(u), -0.10 * bell(u), 0.0),
            "mChest": lambda u: (0.0, -0.08 * bell(u), 0.10 * bell(u)),
            "mShoulderRight": lambda u: (-0.70 * hold_envelope(u), -0.85 * hold_envelope(u), (-0.45 + 0.55 * u) * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, (-1.35 + 0.95 * max(0.0, (u - 0.45) / 0.55)) * hold_envelope(u), 0.0),
            "mWristRight": lambda u: (0.0, -0.30 * hold_envelope(u), 0.0),
        },
    )

    # Salute (right hand to brow)
    anims["salute.anim"] = encode_anim_v1(
        duration=2.2,
        hand_pose=10,  # salute_r
        joints_fn={
            "mChest": lambda u: (0.0, -0.05 * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.0, -0.04 * hold_envelope(u), 0.0),
            "mCollarRight": lambda u: (0.14 * hold_envelope(u), 0.0, 0.0),
            "mShoulderRight": lambda u: (-1.10 * hold_envelope(u), -0.35 * hold_envelope(u), 0.10 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, -1.45 * hold_envelope(u), -0.20 * hold_envelope(u)),
        },
    )

    # Peace sign (right hand raised with peace pose)
    anims["peace.anim"] = encode_anim_v1(
        duration=2.2,
        emote_name="express_smile",
        hand_pose=12,  # peace_r
        joints_fn={
            "mHead": lambda u: (0.10 * hold_envelope(u), 0.0, 0.0),
            "mShoulderRight": lambda u: (-0.95 * hold_envelope(u), -0.55 * hold_envelope(u), 0.15 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, -1.10 * hold_envelope(u), 0.0),
        },
    )

    # Fist pump (right fist pumped upward twice)
    anims["fist_pump.anim"] = encode_anim_v1(
        duration=2.0,
        emote_name="express_smile",
        hand_pose=9,  # fist_r
        joints_fn={
            "mTorso": lambda u: (-0.08 * hold_envelope(u), -0.08 * math.sin(4.0 * math.pi * u) * hold_envelope(u), 0.10 * hold_envelope(u)),
            "mShoulderRight": lambda u: ((-1.25 - 0.35 * math.sin(4.0 * math.pi * u)) * hold_envelope(u), -0.30 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, (-0.80 + 0.35 * math.sin(4.0 * math.pi * u)) * hold_envelope(u), 0.0),
        },
    )

    # Jump for joy (leap upward with both arms raised)
    anims["jumpforjoy.anim"] = encode_anim_v1(
        duration=2.0,
        emote_name="express_laugh_short",
        joints_fn={
            "mTorso": lambda u: (0.0, -0.15 * bell(u), 0.0),
            "mShoulderLeft": lambda u: (1.40 * bell(u), -0.20 * bell(u), 0.0),
            "mShoulderRight": lambda u: (-1.40 * bell(u), -0.20 * bell(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -0.35 * bell(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.35 * bell(u), 0.0),
            "mHipLeft": lambda u: (0.0, -0.30 * bell(u), 0.0),
            "mHipRight": lambda u: (0.0, -0.30 * bell(u), 0.0),
            "mKneeLeft": lambda u: (0.0, 0.70 * bell(u), 0.0),
            "mKneeRight": lambda u: (0.0, 0.70 * bell(u), 0.0),
        },
        pos_fn={
            "mPelvis": lambda u: (0.0, 0.0, 0.45 * bell(u)),
        },
    )

    # Backflip (full backward pitch tuck in air)
    anims["backflip.anim"] = encode_anim_v1(
        duration=1.8,
        num_keys=13,
        joints_fn={
            "mPelvis": lambda u: (0.0, -2.0 * math.pi * u, 0.0),
            "mTorso": lambda u: (0.0, 0.35 * bell(u), 0.0),
            "mHipLeft": lambda u: (0.0, -0.95 * bell(u), 0.0),
            "mHipRight": lambda u: (0.0, -0.95 * bell(u), 0.0),
            "mKneeLeft": lambda u: (0.0, 1.40 * bell(u), 0.0),
            "mKneeRight": lambda u: (0.0, 1.40 * bell(u), 0.0),
            "mShoulderLeft": lambda u: (0.60 * bell(u), -0.70 * bell(u), 0.0),
            "mShoulderRight": lambda u: (-0.60 * bell(u), -0.70 * bell(u), 0.0),
        },
        pos_fn={
            "mPelvis": lambda u: (0.0, 0.0, 0.65 * bell(u)),
        },
    )

    # Yes / No head nods and shakes
    anims["yes_head.anim"] = encode_anim_v1(
        duration=1.8,
        joints_fn={
            "mNeck": lambda u: (0.0, 0.14 * math.sin(4.0 * math.pi * u) * bell(u), 0.0),
            "mHead": lambda u: (0.0, 0.28 * math.sin(4.0 * math.pi * u) * bell(u), 0.0),
        },
    )
    anims["yes_happy.anim"] = encode_anim_v1(
        duration=2.0,
        emote_name="express_smile",
        joints_fn={
            "mChest": lambda u: (0.0, 0.08 * math.sin(4.0 * math.pi * u) * bell(u), 0.0),
            "mNeck": lambda u: (0.0, 0.18 * math.sin(4.0 * math.pi * u) * bell(u), 0.0),
            "mHead": lambda u: (0.0, 0.34 * math.sin(4.0 * math.pi * u) * bell(u), 0.0),
        },
    )
    anims["no_head.anim"] = encode_anim_v1(
        duration=1.8,
        joints_fn={
            "mNeck": lambda u: (0.0, 0.0, 0.18 * math.sin(4.0 * math.pi * u) * bell(u)),
            "mHead": lambda u: (0.0, 0.0, 0.36 * math.sin(4.0 * math.pi * u) * bell(u)),
        },
    )
    anims["no_unhappy.anim"] = encode_anim_v1(
        duration=2.0,
        emote_name="express_frown",
        joints_fn={
            "mTorso": lambda u: (0.0, 0.10 * hold_envelope(u), 0.0),
            "mNeck": lambda u: (0.0, 0.08 * hold_envelope(u), 0.20 * math.sin(4.0 * math.pi * u) * bell(u)),
            "mHead": lambda u: (0.0, 0.10 * hold_envelope(u), 0.38 * math.sin(4.0 * math.pi * u) * bell(u)),
        },
    )

    # Pointing & wagging
    anims["point_me.anim"] = encode_anim_v1(
        duration=2.0,
        hand_pose=8,  # point_r
        joints_fn={
            "mChest": lambda u: (0.0, -0.05 * hold_envelope(u), 0.0),
            "mShoulderRight": lambda u: (-0.45 * hold_envelope(u), -0.60 * hold_envelope(u), -0.35 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, -1.40 * hold_envelope(u), -0.30 * hold_envelope(u)),
        },
    )
    anims["point_you.anim"] = encode_anim_v1(
        duration=2.0,
        hand_pose=8,  # point_r
        joints_fn={
            "mTorso": lambda u: (0.0, 0.08 * hold_envelope(u), -0.10 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.25 * hold_envelope(u), -1.10 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.15 * hold_envelope(u), 0.0),
        },
    )
    anims["angry_fingerwag.anim"] = encode_anim_v1(
        duration=2.2,
        emote_name="express_anger_emote",
        hand_pose=8,
        joints_fn={
            "mHead": lambda u: (0.0, 0.08 * hold_envelope(u), 0.12 * math.sin(6.0 * math.pi * u) * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.50 * hold_envelope(u), -0.85 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.28 * math.sin(8.0 * math.pi * u) * hold_envelope(u), -0.75 * hold_envelope(u), 0.0),
        },
    )
    anims["angry_tantrum.anim"] = encode_anim_v1(
        duration=2.6,
        emote_name="express_anger_emote",
        hand_pose=3,  # fist
        num_keys=13,
        joints_fn={
            "mTorso": lambda u: (0.12 * math.sin(6.0 * math.pi * u) * hold_envelope(u), 0.15 * hold_envelope(u), 0.18 * math.sin(6.0 * math.pi * u) * hold_envelope(u)),
            "mShoulderLeft": lambda u: (0.70 * hold_envelope(u), (-0.70 + 0.40 * math.sin(6.0 * math.pi * u)) * hold_envelope(u), 0.0),
            "mShoulderRight": lambda u: (-0.70 * hold_envelope(u), (-0.70 - 0.40 * math.sin(6.0 * math.pi * u)) * hold_envelope(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -1.00 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.00 * hold_envelope(u), 0.0),
            "mKneeLeft": lambda u: (0.0, 0.45 * max(0.0, math.sin(6.0 * math.pi * u)) * hold_envelope(u), 0.0),
            "mKneeRight": lambda u: (0.0, 0.45 * max(0.0, -math.sin(6.0 * math.pi * u)) * hold_envelope(u), 0.0),
        },
    )

    # Voice / speech gestures
    anims["shout.anim"] = encode_anim_v1(
        duration=2.2,
        emote_name="express_open_mouth",
        joints_fn={
            "mTorso": lambda u: (0.0, -0.14 * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.0, -0.18 * hold_envelope(u), 0.0),
            "mShoulderLeft": lambda u: (0.55 * hold_envelope(u), -0.85 * hold_envelope(u), 0.30 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.55 * hold_envelope(u), -0.85 * hold_envelope(u), -0.30 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -1.25 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.25 * hold_envelope(u), 0.0),
        },
    )
    anims["talk.anim"] = encode_anim_v1(
        duration=2.4,
        loop=True,
        joints_fn={
            "mHead": lambda u: (0.06 * math.sin(2.0 * math.pi * u), 0.08 * math.sin(4.0 * math.pi * u), 0.08 * math.cos(2.0 * math.pi * u)),
            "mShoulderLeft": lambda u: (0.20, -0.35 + 0.12 * math.sin(2.0 * math.pi * u), 0.15),
            "mShoulderRight": lambda u: (-0.20, -0.35 - 0.12 * math.sin(2.0 * math.pi * u), -0.15),
            "mElbowLeft": lambda u: (0.0, -0.75 + 0.18 * math.sin(4.0 * math.pi * u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.75 - 0.18 * math.sin(4.0 * math.pi * u), 0.0),
        },
    )
    anims["whisper.anim"] = encode_anim_v1(
        duration=2.2,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.18 * hold_envelope(u), 0.12 * hold_envelope(u)),
            "mHead": lambda u: (0.08 * hold_envelope(u), 0.10 * hold_envelope(u), -0.15 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.50 * hold_envelope(u), -0.80 * hold_envelope(u), -0.25 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, -1.30 * hold_envelope(u), 0.0),
        },
    )
    anims["whistle.anim"] = encode_anim_v1(
        duration=2.0,
        emote_name="express_kiss",
        joints_fn={
            "mHead": lambda u: (0.0, -0.12 * hold_envelope(u), 0.12 * math.sin(2.0 * math.pi * u)),
            "mShoulderRight": lambda u: (-0.55 * hold_envelope(u), -0.85 * hold_envelope(u), -0.25 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, -1.35 * hold_envelope(u), 0.0),
        },
    )

    # Laugh, wink, playful, idle social gestures
    anims["laugh_short.anim"] = encode_anim_v1(
        duration=1.8,
        emote_name="express_laugh_short",
        joints_fn={
            "mTorso": lambda u: (0.0, -0.10 * hold_envelope(u) + 0.08 * math.sin(8.0 * math.pi * u) * bell(u), 0.0),
            "mChest": lambda u: (0.0, 0.10 * math.sin(8.0 * math.pi * u) * bell(u), 0.0),
            "mHead": lambda u: (0.0, -0.18 * hold_envelope(u) + 0.10 * math.sin(8.0 * math.pi * u) * bell(u), 0.0),
            "mShoulderLeft": lambda u: (0.15 * hold_envelope(u), 0.0, 0.0),
            "mShoulderRight": lambda u: (-0.15 * hold_envelope(u), 0.0, 0.0),
        },
    )
    anims["wink_hollywood.anim"] = encode_anim_v1(
        duration=2.4,
        emote_name="express_wink_emote",
        hand_pose=8,
        joints_fn={
            "mTorso": lambda u: (-0.08 * hold_envelope(u), -0.06 * hold_envelope(u), 0.14 * hold_envelope(u)),
            "mHead": lambda u: (0.12 * hold_envelope(u), -0.06 * hold_envelope(u), -0.10 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.40 * hold_envelope(u), -0.85 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.45 * hold_envelope(u), 0.0),
        },
    )
    anims["impatient.anim"] = encode_anim_v1(
        duration=2.8,
        emote_name="express_bored_emote",
        loop=True,
        joints_fn={
            "mTorso": lambda u: (0.08, 0.0, 0.0),
            "mHead": lambda u: (0.06 * math.sin(2.0 * math.pi * u), 0.05, 0.10 * math.cos(2.0 * math.pi * u)),
            "mShoulderLeft": lambda u: (0.45, -0.15, 0.25),
            "mShoulderRight": lambda u: (-0.45, -0.15, -0.25),
            "mElbowLeft": lambda u: (0.0, -1.15, 0.35),
            "mElbowRight": lambda u: (0.0, -1.15, -0.35),
            "mAnkleRight": lambda u: (0.0, -0.25 * max(0.0, math.sin(6.0 * math.pi * u)), 0.0),
        },
    )
    anims["musclebeach.anim"] = encode_anim_v1(
        duration=3.0,
        emote_name="express_toothsmile",
        hand_pose=3,  # fist
        joints_fn={
            "mChest": lambda u: (0.0, -0.16 * hold_envelope(u), 0.0),
            "mShoulderLeft": lambda u: (1.15 * hold_envelope(u), 0.0, -0.15 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-1.15 * hold_envelope(u), 0.0, 0.15 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -1.45 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.45 * hold_envelope(u), 0.0),
        },
    )
    anims["kissmybutt.anim"] = encode_anim_v1(
        duration=2.6,
        joints_fn={
            "mPelvis": lambda u: (0.14 * math.sin(4.0 * math.pi * u) * hold_envelope(u), 0.20 * hold_envelope(u), math.pi * 0.75 * hold_envelope(u)),
            "mTorso": lambda u: (0.0, 0.30 * hold_envelope(u), -0.35 * hold_envelope(u)),
            "mHead": lambda u: (0.0, -0.15 * hold_envelope(u), -0.60 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.30 * hold_envelope(u), 0.45 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.60 * hold_envelope(u), 0.0),
        },
    )
    anims["nyanya.anim"] = encode_anim_v1(
        duration=2.4,
        emote_name="express_tongue_out",
        joints_fn={
            "mHead": lambda u: (0.16 * math.sin(6.0 * math.pi * u) * hold_envelope(u), 0.0, 0.14 * math.sin(6.0 * math.pi * u) * hold_envelope(u)),
            "mShoulderLeft": lambda u: (0.75 * hold_envelope(u), -0.65 * hold_envelope(u), 0.0),
            "mShoulderRight": lambda u: (-0.75 * hold_envelope(u), -0.65 * hold_envelope(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -1.35 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.35 * hold_envelope(u), 0.0),
        },
    )
    anims["drink.anim"] = encode_anim_v1(
        duration=2.6,
        hand_pose=9,
        joints_fn={
            "mHead": lambda u: (0.0, -0.24 * hold_envelope(u, 0.30, 0.70), 0.0),
            "mShoulderRight": lambda u: (-0.45 * hold_envelope(u), -0.95 * hold_envelope(u), -0.20 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, -1.35 * hold_envelope(u), 0.0),
            "mWristRight": lambda u: (0.0, -0.35 * hold_envelope(u, 0.30, 0.70), 0.0),
        },
    )
    anims["brush.anim"] = encode_anim_v1(
        duration=2.2,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.08 * hold_envelope(u), 0.10 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.40 * hold_envelope(u), (-0.55 + 0.25 * math.sin(6.0 * math.pi * u)) * hold_envelope(u), -0.35 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, -1.05 * hold_envelope(u), 0.0),
        },
    )
    anims["stretch.anim"] = encode_anim_v1(
        duration=3.0,
        joints_fn={
            "mTorso": lambda u: (0.0, -0.18 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mChest": lambda u: (0.0, -0.14 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mHead": lambda u: (0.0, -0.18 * hold_envelope(u, 0.25, 0.75), 0.0),
            "mShoulderLeft": lambda u: (1.50 * hold_envelope(u, 0.25, 0.75), -0.25 * hold_envelope(u), 0.0),
            "mShoulderRight": lambda u: (-1.50 * hold_envelope(u, 0.25, 0.75), -0.25 * hold_envelope(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -0.20 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.20 * hold_envelope(u), 0.0),
        },
    )
    anims["sleep.anim"] = encode_anim_v1(
        duration=4.0,
        loop=True,
        joints_fn={
            "mPelvis": lambda u: (0.0, -1.52, 0.0),
            "mTorso": lambda u: (0.0, 0.03 * math.sin(2.0 * math.pi * u), 0.0),
            "mHead": lambda u: (0.20, 0.05, 0.15),
            "mShoulderLeft": lambda u: (0.25, -0.20, 0.15),
            "mShoulderRight": lambda u: (-0.25, -0.20, -0.15),
            "mElbowLeft": lambda u: (0.0, -0.55, 0.0),
            "mElbowRight": lambda u: (0.0, -0.55, 0.0),
            "mKneeLeft": lambda u: (0.0, 0.15, 0.0),
            "mKneeRight": lambda u: (0.0, 0.20, 0.0),
        },
        pos_fn={"mPelvis": lambda u: (0.0, 0.0, -0.82)},
    )
    anims["dead.anim"] = encode_anim_v1(
        duration=3.0,
        loop=True,
        joints_fn={
            "mPelvis": lambda u: (0.0, -1.55, 0.0),
            "mHead": lambda u: (0.35, 0.0, 0.30),
            "mShoulderLeft": lambda u: (0.65, 0.0, 0.20),
            "mShoulderRight": lambda u: (-0.80, 0.0, -0.25),
            "mElbowLeft": lambda u: (0.0, -0.30, 0.0),
            "mElbowRight": lambda u: (0.0, -0.45, 0.0),
            "mHipLeft": lambda u: (0.12, 0.0, 0.0),
            "mHipRight": lambda u: (-0.15, 0.0, 0.0),
        },
        pos_fn={"mPelvis": lambda u: (0.0, 0.0, -0.85)},
    )
    anims["surf.anim"] = encode_anim_v1(
        duration=2.8,
        loop=True,
        joints_fn={
            "mPelvis": lambda u: (0.08 * math.sin(2.0 * math.pi * u), 0.12, 0.60),
            "mTorso": lambda u: (-0.06 * math.sin(2.0 * math.pi * u), 0.15, -0.35),
            "mHead": lambda u: (0.0, -0.10, -0.25),
            "mShoulderLeft": lambda u: (1.05 + 0.12 * math.sin(2.0 * math.pi * u), 0.0, 0.0),
            "mShoulderRight": lambda u: (-1.05 - 0.12 * math.sin(2.0 * math.pi * u), 0.0, 0.0),
            "mHipLeft": lambda u: (0.18, -0.35, 0.0),
            "mHipRight": lambda u: (-0.18, -0.35, 0.0),
            "mKneeLeft": lambda u: (0.0, 0.55, 0.0),
            "mKneeRight": lambda u: (0.0, 0.55, 0.0),
        },
    )
    anims["yoga_float.anim"] = encode_anim_v1(
        duration=4.0,
        loop=True,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.04 * math.sin(2.0 * math.pi * u), 0.0),
            "mHead": lambda u: (0.0, 0.06, 0.0),
            "mShoulderLeft": lambda u: (0.35, -0.30, 0.25),
            "mShoulderRight": lambda u: (-0.35, -0.30, -0.25),
            "mElbowLeft": lambda u: (0.0, -0.85, 0.20),
            "mElbowRight": lambda u: (0.0, -0.85, -0.20),
            "mHipLeft": lambda u: (0.65, -1.10, 0.40),
            "mHipRight": lambda u: (-0.65, -1.10, -0.40),
            "mKneeLeft": lambda u: (0.0, 1.85, 0.0),
            "mKneeRight": lambda u: (0.0, 1.85, 0.0),
        },
        pos_fn={"mPelvis": lambda u: (0.0, 0.0, 0.35 + 0.08 * math.sin(2.0 * math.pi * u))},
    )

    # --- Expressive Body + Facial Gestures (non-EXPRESS_ counterparts) ---
    anims["express_afraid.anim"] = encode_anim_v1(
        duration=2.4,
        emote_name="express_afraid_emote",
        joints_fn={
            "mTorso": lambda u: (0.0, -0.18 * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.0, -0.12 * hold_envelope(u), 0.14 * math.sin(4.0 * math.pi * u) * hold_envelope(u)),
            "mShoulderLeft": lambda u: (0.65 * hold_envelope(u), -0.80 * hold_envelope(u), 0.25 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.65 * hold_envelope(u), -0.80 * hold_envelope(u), -0.25 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -1.25 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.25 * hold_envelope(u), 0.0),
        },
    )
    anims["express_anger.anim"] = encode_anim_v1(
        duration=2.4,
        emote_name="express_anger_emote",
        hand_pose=3,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.16 * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.0, 0.14 * hold_envelope(u), 0.0),
            "mShoulderLeft": lambda u: (0.35 * hold_envelope(u), -0.35 * hold_envelope(u), 0.15 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.35 * hold_envelope(u), -0.35 * hold_envelope(u), -0.15 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -0.95 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.95 * hold_envelope(u), 0.0),
        },
    )
    anims["express_laugh.anim"] = encode_anim_v1(
        duration=2.8,
        emote_name="express_laugh_emote",
        num_keys=13,
        joints_fn={
            "mTorso": lambda u: (0.0, (0.18 + 0.12 * math.sin(8.0 * math.pi * u)) * hold_envelope(u), 0.0),
            "mChest": lambda u: (0.0, 0.10 * math.sin(8.0 * math.pi * u) * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.0, (-0.16 + 0.14 * math.sin(8.0 * math.pi * u)) * hold_envelope(u), 0.0),
            "mShoulderLeft": lambda u: (0.25 * hold_envelope(u), -0.45 * hold_envelope(u), 0.30 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.25 * hold_envelope(u), -0.45 * hold_envelope(u), -0.30 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -1.05 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.05 * hold_envelope(u), 0.0),
        },
    )
    anims["express_bored.anim"] = encode_anim_v1(
        duration=2.8,
        emote_name="express_bored_emote",
        joints_fn={
            "mTorso": lambda u: (0.06 * hold_envelope(u), 0.14 * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.12 * hold_envelope(u), 0.18 * hold_envelope(u), -0.15 * hold_envelope(u)),
            "mCollarLeft": lambda u: (-0.08 * hold_envelope(u), 0.0, 0.0),
            "mCollarRight": lambda u: (0.08 * hold_envelope(u), 0.0, 0.0),
        },
    )
    anims["express_cry.anim"] = encode_anim_v1(
        duration=3.0,
        emote_name="express_cry_emote",
        joints_fn={
            "mTorso": lambda u: (0.0, (0.22 + 0.06 * math.sin(6.0 * math.pi * u)) * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.0, 0.25 * hold_envelope(u), 0.0),
            "mShoulderLeft": lambda u: (0.45 * hold_envelope(u), -0.95 * hold_envelope(u), 0.30 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.45 * hold_envelope(u), -0.95 * hold_envelope(u), -0.30 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -1.45 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.45 * hold_envelope(u), 0.0),
        },
    )
    anims["express_embarrased.anim"] = encode_anim_v1(
        duration=2.4,
        emote_name="express_embarrassed_emote",
        joints_fn={
            "mTorso": lambda u: (0.0, 0.12 * hold_envelope(u), 0.12 * hold_envelope(u)),
            "mHead": lambda u: (0.14 * hold_envelope(u), 0.22 * hold_envelope(u), -0.22 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.45 * hold_envelope(u), -0.85 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.35 * hold_envelope(u), 0.0),
        },
    )
    anims["express_repulsed.anim"] = encode_anim_v1(
        duration=2.2,
        emote_name="express_repulsed_emote",
        joints_fn={
            "mTorso": lambda u: (0.0, -0.20 * hold_envelope(u), -0.14 * hold_envelope(u)),
            "mHead": lambda u: (-0.10 * hold_envelope(u), -0.14 * hold_envelope(u), 0.28 * hold_envelope(u)),
            "mShoulderLeft": lambda u: (0.40 * hold_envelope(u), -0.75 * hold_envelope(u), 0.0),
            "mShoulderRight": lambda u: (-0.40 * hold_envelope(u), -0.75 * hold_envelope(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -0.55 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.55 * hold_envelope(u), 0.0),
        },
    )
    anims["express_sad.anim"] = encode_anim_v1(
        duration=2.8,
        emote_name="express_sad_emote",
        joints_fn={
            "mTorso": lambda u: (0.0, 0.18 * hold_envelope(u), 0.0),
            "mChest": lambda u: (0.0, 0.12 * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.08 * hold_envelope(u), 0.28 * hold_envelope(u), 0.0),
            "mCollarLeft": lambda u: (-0.10 * hold_envelope(u), 0.0, 0.0),
            "mCollarRight": lambda u: (0.10 * hold_envelope(u), 0.0, 0.0),
        },
    )
    anims["express_shrug.anim"] = encode_anim_v1(
        duration=2.0,
        emote_name="express_shrug_emote",
        joints_fn={
            "mHead": lambda u: (0.18 * hold_envelope(u), 0.0, 0.10 * hold_envelope(u)),
            "mCollarLeft": lambda u: (0.24 * hold_envelope(u), 0.0, 0.0),
            "mCollarRight": lambda u: (-0.24 * hold_envelope(u), 0.0, 0.0),
            "mShoulderLeft": lambda u: (0.40 * hold_envelope(u), -0.25 * hold_envelope(u), -0.25 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.40 * hold_envelope(u), -0.25 * hold_envelope(u), 0.25 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -0.95 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.95 * hold_envelope(u), 0.0),
        },
    )
    anims["express_surprise.anim"] = encode_anim_v1(
        duration=2.0,
        emote_name="express_surprise_emote",
        joints_fn={
            "mTorso": lambda u: (0.0, -0.16 * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.0, -0.12 * hold_envelope(u), 0.0),
            "mShoulderLeft": lambda u: (0.55 * hold_envelope(u), -0.60 * hold_envelope(u), 0.0),
            "mShoulderRight": lambda u: (-0.55 * hold_envelope(u), -0.60 * hold_envelope(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -1.00 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.00 * hold_envelope(u), 0.0),
        },
    )
    anims["express_wink.anim"] = encode_anim_v1(
        duration=2.0,
        emote_name="express_wink_emote",
        joints_fn={
            "mHead": lambda u: (0.12 * hold_envelope(u), -0.06 * hold_envelope(u), -0.12 * hold_envelope(u)),
            "mChest": lambda u: (0.0, 0.0, 0.08 * hold_envelope(u)),
        },
    )
    anims["express_worry.anim"] = encode_anim_v1(
        duration=2.4,
        emote_name="express_worry_emote",
        joints_fn={
            "mTorso": lambda u: (0.0, 0.12 * hold_envelope(u), 0.0),
            "mHead": lambda u: (0.10 * hold_envelope(u), 0.14 * hold_envelope(u), 0.12 * math.sin(2.0 * math.pi * u) * hold_envelope(u)),
            "mShoulderLeft": lambda u: (0.20 * hold_envelope(u), -0.45 * hold_envelope(u), 0.30 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.20 * hold_envelope(u), -0.45 * hold_envelope(u), -0.30 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -0.95 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.95 * hold_envelope(u), 0.0),
        },
    )

    # --- Rock-Paper-Scissors ---
    anims["rps_countdown.anim"] = encode_anim_v1(
        duration=2.2,
        hand_pose=9,  # fist_r
        joints_fn={
            "mShoulderRight": lambda u: (-0.25 * hold_envelope(u), (-0.55 - 0.25 * math.sin(6.0 * math.pi * u)) * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, (-0.95 + 0.30 * math.sin(6.0 * math.pi * u)) * hold_envelope(u), 0.0),
        },
    )
    anims["rps_rock.anim"] = encode_anim_v1(
        duration=1.6,
        hand_pose=9,  # fist_r
        joints_fn={
            "mShoulderRight": lambda u: (-0.20 * hold_envelope(u), -0.80 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.55 * hold_envelope(u), 0.0),
        },
    )
    anims["rps_paper.anim"] = encode_anim_v1(
        duration=1.6,
        hand_pose=13,  # palm_r
        joints_fn={
            "mShoulderRight": lambda u: (-0.20 * hold_envelope(u), -0.85 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.40 * hold_envelope(u), 0.0),
        },
    )
    anims["rps_scissors.anim"] = encode_anim_v1(
        duration=1.6,
        hand_pose=12,  # peace_r
        joints_fn={
            "mShoulderRight": lambda u: (-0.20 * hold_envelope(u), -0.85 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.45 * hold_envelope(u), 0.0),
        },
    )

    # --- Combat / Action ---
    anims["punch_l.anim"] = encode_anim_v1(
        duration=1.0,
        hand_pose=6,  # fist_l
        joints_fn={
            "mTorso": lambda u: (0.0, 0.12 * bell(u), -0.35 * bell(u)),
            "mShoulderLeft": lambda u: (0.20 * bell(u), -1.30 * bell(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -0.15 * bell(u), 0.0),
            "mShoulderRight": lambda u: (-0.25 * bell(u), -0.45 * bell(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.10 * bell(u), 0.0),
        },
    )
    anims["punch_r.anim"] = encode_anim_v1(
        duration=1.0,
        hand_pose=9,  # fist_r
        joints_fn={
            "mTorso": lambda u: (0.0, 0.12 * bell(u), 0.35 * bell(u)),
            "mShoulderRight": lambda u: (-0.20 * bell(u), -1.30 * bell(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.15 * bell(u), 0.0),
            "mShoulderLeft": lambda u: (0.25 * bell(u), -0.45 * bell(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -1.10 * bell(u), 0.0),
        },
    )
    anims["punch_onetwo.anim"] = encode_anim_v1(
        duration=1.6,
        hand_pose=3,  # fist
        joints_fn={
            "mTorso": lambda u: (0.0, 0.12 * bell(u), 0.35 * math.sin(2.0 * math.pi * u)),
            "mShoulderLeft": lambda u: (0.20 * bell(u), (-0.50 - 0.85 * max(0.0, math.sin(2.0 * math.pi * u))) * hold_envelope(u), 0.0),
            "mShoulderRight": lambda u: (-0.20 * bell(u), (-0.50 - 0.85 * max(0.0, -math.sin(2.0 * math.pi * u))) * hold_envelope(u), 0.0),
            "mElbowLeft": lambda u: (0.0, (-1.00 + 0.80 * max(0.0, math.sin(2.0 * math.pi * u))) * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, (-1.00 + 0.80 * max(0.0, -math.sin(2.0 * math.pi * u))) * hold_envelope(u), 0.0),
        },
    )
    anims["kick_roundhouse_r.anim"] = encode_anim_v1(
        duration=1.4,
        joints_fn={
            "mPelvis": lambda u: (0.25 * bell(u), 0.0, 0.85 * bell(u)),
            "mTorso": lambda u: (-0.30 * bell(u), 0.0, -0.35 * bell(u)),
            "mHipRight": lambda u: (-0.95 * bell(u), -0.85 * bell(u), 0.0),
            "mKneeRight": lambda u: (0.0, 0.25 * bell(u), 0.0),
            "mShoulderLeft": lambda u: (0.50 * bell(u), -0.40 * bell(u), 0.0),
            "mShoulderRight": lambda u: (-0.50 * bell(u), -0.40 * bell(u), 0.0),
        },
    )
    anims["sword_strike_r.anim"] = encode_anim_v1(
        duration=1.2,
        hand_pose=9,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.14 * bell(u), (-0.35 + 0.75 * u) * bell(u)),
            "mShoulderRight": lambda u: ((-1.25 + 1.15 * u) * hold_envelope(u), (-0.95 + 0.70 * u) * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.35 * hold_envelope(u), 0.0),
        },
    )
    anims["throw_r.anim"] = encode_anim_v1(
        duration=1.2,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.15 * bell(u), (-0.40 + 0.80 * u) * bell(u)),
            "mShoulderRight": lambda u: ((-1.35 + 0.90 * u) * hold_envelope(u), (0.35 - 1.45 * u) * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, (-0.90 + 0.75 * u) * hold_envelope(u), 0.0),
        },
    )

    # --- Hold & Aim weapons ---
    def hold_aim(duration: float, pitch_r: float, pitch_l: float, elbow_r: float, elbow_l: float, twist: float) -> bytes:
        return encode_anim_v1(
            duration=duration,
            loop=True,
            hand_pose=9,
            joints_fn={
                "mTorso": lambda u: (0.0, 0.04, twist),
                "mHead": lambda u: (0.0, 0.0, -twist * 0.8),
                "mShoulderRight": lambda u: (-0.30, pitch_r, -0.15),
                "mElbowRight": lambda u: (0.0, elbow_r, 0.0),
                "mShoulderLeft": lambda u: (0.30, pitch_l, 0.25),
                "mElbowLeft": lambda u: (0.0, elbow_l, 0.0),
            },
        )

    anims["aim_r_bazooka.anim"] = hold_aim(2.0, -1.25, -1.05, -0.95, -0.85, 0.35)
    anims["aim_l_bow.anim"] = hold_aim(2.0, -0.95, -1.35, -1.35, -0.15, -0.45)
    anims["aim_r_rifle.anim"] = hold_aim(2.0, -1.15, -1.05, -0.75, -0.65, 0.30)
    anims["hold_r_bazooka.anim"] = hold_aim(2.4, -0.75, -0.65, -0.85, -0.75, 0.20)
    anims["hold_l_bow.anim"] = hold_aim(2.4, -0.40, -0.75, -0.55, -0.45, -0.20)
    anims["hold_r_handgun.anim"] = hold_aim(2.4, -0.65, -0.25, -0.70, -0.35, 0.15)
    anims["hold_r_rifle.anim"] = hold_aim(2.4, -0.60, -0.55, -0.80, -0.75, 0.20)
    anims["hold_throw_r.anim"] = hold_aim(2.0, 0.25, -0.30, -1.05, -0.40, -0.30)
    anims["shoot_l_bow.anim"] = encode_anim_v1(
        duration=1.2,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.0, -0.45 * hold_envelope(u)),
            "mShoulderLeft": lambda u: (0.25 * hold_envelope(u), -1.35 * hold_envelope(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -0.15 * hold_envelope(u), 0.0),
            "mShoulderRight": lambda u: (-0.45 * hold_envelope(u), (-1.05 + 0.35 * u) * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, (-1.40 + 0.45 * u) * hold_envelope(u), 0.0),
        },
    )

    # --- Smoke ---
    anims["smoke_idle.anim"] = encode_anim_v1(
        duration=3.0,
        loop=True,
        joints_fn={
            "mShoulderRight": lambda u: (-0.25, -0.45 + 0.04 * math.sin(2.0 * math.pi * u), -0.15),
            "mElbowRight": lambda u: (0.0, -1.05, 0.0),
            "mWristRight": lambda u: (0.0, -0.15, 0.0),
        },
    )
    anims["smoke_inhale.anim"] = encode_anim_v1(
        duration=2.6,
        joints_fn={
            "mHead": lambda u: (0.0, -0.10 * hold_envelope(u, 0.30, 0.70), 0.0),
            "mShoulderRight": lambda u: (-0.40 * hold_envelope(u), -0.90 * hold_envelope(u), -0.25 * hold_envelope(u)),
            "mElbowRight": lambda u: (0.0, -1.40 * hold_envelope(u), 0.0),
        },
    )
    anims["smoke_throw_down.anim"] = encode_anim_v1(
        duration=1.6,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.14 * bell(u), 0.12 * bell(u)),
            "mShoulderRight": lambda u: (-0.30 * hold_envelope(u), (-0.85 + 0.90 * u) * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, (-0.95 + 0.70 * u) * hold_envelope(u), 0.0),
        },
    )

    # --- Misc viewer-local body animations ---
    anims["motorcycle_sit.anim"] = encode_anim_v1(
        duration=3.0,
        loop=True,
        hand_pose=3,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.25, 0.0),
            "mHead": lambda u: (0.0, -0.18, 0.0),
            "mShoulderLeft": lambda u: (0.25, -0.95, 0.0),
            "mShoulderRight": lambda u: (-0.25, -0.95, 0.0),
            "mElbowLeft": lambda u: (0.0, -0.45, 0.0),
            "mElbowRight": lambda u: (0.0, -0.45, 0.0),
            "mHipLeft": lambda u: (0.35, -0.95, 0.0),
            "mHipRight": lambda u: (-0.35, -0.95, 0.0),
            "mKneeLeft": lambda u: (0.0, 1.35, 0.0),
            "mKneeRight": lambda u: (0.0, 1.35, 0.0),
        },
    )
    anims["sit_to_stand.anim"] = encode_anim_v1(
        duration=1.2,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.35 * (1.0 - u), 0.0),
            "mHipLeft": lambda u: (0.0, -1.10 * (1.0 - u), 0.0),
            "mHipRight": lambda u: (0.0, -1.10 * (1.0 - u), 0.0),
            "mKneeLeft": lambda u: (0.0, 1.25 * (1.0 - u), 0.0),
            "mKneeRight": lambda u: (0.0, 1.25 * (1.0 - u), 0.0),
        },
    )
    anims["stride.anim"] = encode_anim_v1(
        duration=1.1,
        loop=True,
        num_keys=13,
        joints_fn={
            "mPelvis": lambda u: (0.05 * math.sin(2.0 * math.pi * u), 0.0, 0.10 * math.cos(2.0 * math.pi * u)),
            "mTorso": lambda u: (0.0, 0.06, -0.12 * math.cos(2.0 * math.pi * u)),
            "mHipLeft": lambda u: (0.0, -0.50 * math.sin(2.0 * math.pi * u), 0.0),
            "mHipRight": lambda u: (0.0, 0.50 * math.sin(2.0 * math.pi * u), 0.0),
            "mKneeLeft": lambda u: (0.0, 0.55 * max(0.0, math.sin(2.0 * math.pi * u)), 0.0),
            "mKneeRight": lambda u: (0.0, 0.55 * max(0.0, -math.sin(2.0 * math.pi * u)), 0.0),
            "mShoulderLeft": lambda u: (0.08, 0.45 * math.sin(2.0 * math.pi * u), 0.0),
            "mShoulderRight": lambda u: (-0.08, -0.45 * math.sin(2.0 * math.pi * u), 0.0),
        },
    )
    anims["turn_180.anim"] = encode_anim_v1(
        duration=1.2,
        joints_fn={
            "mPelvis": lambda u: (0.0, 0.0, math.pi * u),
            "mTorso": lambda u: (0.0, 0.0, 0.15 * bell(u)),
            "mHead": lambda u: (0.0, 0.0, 0.15 * bell(u)),
        },
    )
    anims["turnback_180.anim"] = encode_anim_v1(
        duration=1.2,
        joints_fn={
            "mPelvis": lambda u: (0.0, 0.0, math.pi * (1.0 - u)),
            "mTorso": lambda u: (0.0, 0.0, -0.15 * bell(u)),
            "mHead": lambda u: (0.0, 0.0, -0.15 * bell(u)),
        },
    )
    anims["tryon_shirt.anim"] = encode_anim_v1(
        duration=2.4,
        joints_fn={
            "mTorso": lambda u: (0.0, 0.05 * hold_envelope(u), 0.25 * math.sin(2.0 * math.pi * u)),
            "mHead": lambda u: (0.0, 0.22 * hold_envelope(u), 0.0),
            "mShoulderLeft": lambda u: (0.50 * hold_envelope(u), -0.25 * hold_envelope(u), 0.0),
            "mShoulderRight": lambda u: (-0.50 * hold_envelope(u), -0.25 * hold_envelope(u), 0.0),
            "mElbowLeft": lambda u: (0.0, -0.60 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -0.60 * hold_envelope(u), 0.0),
        },
    )
    anims["snapshot.anim"] = encode_anim_v1(
        duration=1.6,
        joints_fn={
            "mHead": lambda u: (0.0, 0.06 * hold_envelope(u), 0.0),
            "mShoulderLeft": lambda u: (0.45 * hold_envelope(u), -0.90 * hold_envelope(u), 0.25 * hold_envelope(u)),
            "mShoulderRight": lambda u: (-0.45 * hold_envelope(u), -0.90 * hold_envelope(u), -0.25 * hold_envelope(u)),
            "mElbowLeft": lambda u: (0.0, -1.25 * hold_envelope(u), 0.0),
            "mElbowRight": lambda u: (0.0, -1.25 * hold_envelope(u), 0.0),
        },
    )

    return anims


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pack", type=Path, default=DEFAULT_PACK_PATH)
    args = parser.parse_args()

    existing = unpack(args.pack.read_bytes())
    preserved = {name: existing[name] for name in PRESERVED_ENTRIES if name in existing}
    if len(preserved) != len(PRESERVED_ENTRIES):
        missing = sorted(PRESERVED_ENTRIES - set(preserved.keys()))
        raise SystemExit(f"Missing preserved entries in {args.pack}: {missing}")

    generated = generate_new_anims()
    overlap = set(preserved.keys()) & set(generated.keys())
    if overlap:
        raise SystemExit(f"Generated entries overlap preserved entries: {sorted(overlap)}")

    merged = {**preserved, **generated}
    with tempfile.TemporaryDirectory() as tmpdir:
        tmp = Path(tmpdir)
        for name, data in merged.items():
            (tmp / name).write_bytes(data)
        blob = pack(tmp)
    args.pack.write_bytes(blob)
    print(f"wrote {args.pack} ({len(merged)} entries: {len(preserved)} preserved + {len(generated)} generated, {len(blob)} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
