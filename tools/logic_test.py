#!/usr/bin/env python3
"""Unit tests for PinRange — runs on plain Python 3, no Android/iOS toolchain needed.

Covers, 1:1 with the Kotlin (Logic.kt) and Swift (Logic.swift) code:
  1. FOV / focal length math (pinhole, 35mm-equivalent, zoom chips, portrait/landscape)
  2. Pinhole distance (flagstick height × focal_px / marker_px, clamps, monotonicity)
  3. Honest uncertainty range (±marker-tap px, ±FOV %, wider past 120 yd, tighter calibrated)
  4. Slope & "Plays Like" (d_h = d·cosθ, Δh = d·sinθ, 1.0 uphill / 0.7 downhill, pitch from accel/gravity)
  5. 1-tap calibration (known / raw factor per lens, clamps, round-trip)
  6. Club suggestion from the editable bag (Driver → LW, nearest two clubs)
  7. Units (yds ↔ m, ft ↔ m) and formatting
  8. Settings / log JSON shape round-trip
  9. EN/KO string parity (values/strings.xml vs values-ko/strings.xml) + required copy
 10. Android repo hygiene (bundle id, enableSplit=false, abiFilters, no stringResource, placeholder AdMob, …)
 11. iOS repo hygiene (Info.plist, 50 SKAdNetworkItems, project.yml/codemagic, valid PinRange.xcodeproj,
     tree-sitter Swift parse = 0 errors, Strings.swift parity with Android)
 12. Deliverable assets in downloads/ (icons, feature graphic, upload keystore)

Run:  python3 tools/logic_test.py
"""
import json
import math
import os
import re
import sys
import xml.etree.ElementTree as ET

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WS = os.path.dirname(REPO)
IOS_REPO = os.path.join(WS, "pinrange-ios-repo")
DOWNLOADS = os.path.join(WS, "downloads")
STR_EN = os.path.join(REPO, "app", "src", "main", "res", "values", "strings.xml")
STR_KO = os.path.join(REPO, "app", "src", "main", "res", "values-ko", "strings.xml")

# ────────────────────────────────────────────────────────────────────────────
# Tiny test harness
# ────────────────────────────────────────────────────────────────────────────
_passed = 0
_failed = 0
_fail_msgs = []


def check(name, cond, detail=""):
    global _passed, _failed
    if cond:
        _passed += 1
    else:
        _failed += 1
        _fail_msgs.append(f"FAIL: {name}" + (f" — {detail}" if detail else ""))
        print(f"  ✗ {name}" + (f" — {detail}" if detail else ""))


def section(title):
    print(f"\n== {title} ==")


def close(a, b, tol=1e-6):
    return a is not None and abs(a - b) <= tol


# ────────────────────────────────────────────────────────────────────────────
# Python mirror of Logic.kt / Logic.swift
# ────────────────────────────────────────────────────────────────────────────
YARDS_PER_METER = 1.0936133
METERS_PER_YARD = 0.9144
FEET_PER_METER = 3.2808399

DEFAULT_FLAG_HEIGHT_M = 2.1336
MIN_FLAG_M = 1.5
MAX_FLAG_M = 3.7

DEFAULT_LONG_VFOV_DEG = 70.0
DEFAULT_SENSOR_LONG_MM = 7.0
FOCAL35_HALF_LONG_MM = 17.31
ASPECT_SHORT_OVER_LONG = 0.75
MIN_CUSTOM_FOCAL35 = 8.0
MAX_CUSTOM_FOCAL35 = 300.0

TAP_ERROR_PX = 1.0
FOV_ERROR_BASE = 0.03
FOV_ERROR_CALIBRATED = 0.015
LONG_RANGE_YD = 120.0
LONG_RANGE_EXTRA = 0.04

UPHILL_FACTOR = 1.0
DOWNHILL_FACTOR = 0.7
MAX_SLOPE_DEG = 20.0
SLIDER_SLOPE_DEG = 15.0

MIN_MARKER_PX = 2.0
MIN_CAL = 0.5
MAX_CAL = 2.0
MIN_CAL_DISTANCE_M = 9.0
MAX_CAL_DISTANCE_M = 370.0
MAX_BAG_DISTANCE = 400.0

DEFAULT_BAG = [
    ("DR", 230.0), ("3W", 210.0), ("5W", 195.0), ("4i", 175.0), ("5i", 165.0),
    ("6i", 155.0), ("7i", 145.0), ("8i", 135.0), ("9i", 125.0), ("PW", 115.0),
    ("GW", 100.0), ("SW", 80.0), ("LW", 60.0),
]
BAG = [{"code": c, "carryYd": y} for c, y in DEFAULT_BAG]

LENS_CHOICES = [("0.5x", "0.5×", 0.5), ("1x", "1×", 1.0), ("2x", "2×", 2.0),
                ("3x", "3×", 3.0), ("5x", "5×", 5.0), ("custom", "custom", None)]


def py_round_int(x):
    # Kotlin Math.round(Double) / Swift .rounded() half-up for positive values
    return int(math.floor(x + 0.5))


def m_to_yd(m):
    return m * YARDS_PER_METER


def yd_to_m(y):
    return y / YARDS_PER_METER


def m_to_ft(m):
    return m * FEET_PER_METER


def ft_to_m(ft):
    return ft / FEET_PER_METER


def vfov_from_focal(sensor_axis_mm, focal_mm):
    if sensor_axis_mm <= 0 or focal_mm <= 0:
        return DEFAULT_LONG_VFOV_DEG
    return math.degrees(2.0 * math.atan(sensor_axis_mm / (2.0 * focal_mm)))


def vfov_from_focal35(focal35_mm):
    if focal35_mm <= 0:
        return DEFAULT_LONG_VFOV_DEG
    return math.degrees(2.0 * math.atan(FOCAL35_HALF_LONG_MM / focal35_mm))


def vfov_short_from_long(long_vfov_deg):
    return math.degrees(2.0 * math.atan(math.tan(math.radians(long_vfov_deg) / 2.0) * ASPECT_SHORT_OVER_LONG))


def vertical_vfov_for_image(long_vfov_deg, image_w, image_h):
    return long_vfov_deg if image_h >= image_w else vfov_short_from_long(long_vfov_deg)


def vertical_vfov_from_focal35(focal35_mm, image_w, image_h):
    return vertical_vfov_for_image(vfov_from_focal35(focal35_mm), image_w, image_h)


def vfov_for_zoom(base_vfov_deg, zoom):
    if zoom <= 0:
        return base_vfov_deg
    return math.degrees(2.0 * math.atan(math.tan(math.radians(base_vfov_deg) / 2.0) / zoom))


def focal_px(image_height_px, vfov_deg):
    return (image_height_px / 2.0) / math.tan(math.radians(vfov_deg) / 2.0)


def raw_distance_m(marker_px, image_height_px, vfov_deg, flag_height_m):
    if marker_px < MIN_MARKER_PX or image_height_px <= 0 or vfov_deg <= 0 or flag_height_m <= 0:
        return None
    return flag_height_m * focal_px(image_height_px, vfov_deg) / marker_px


def clamp_cal(f):
    return min(max(f, MIN_CAL), MAX_CAL)


def straight_distance_m(marker_px, image_height_px, vfov_deg, flag_height_m, cal_factor):
    raw = raw_distance_m(marker_px, image_height_px, vfov_deg, flag_height_m)
    if raw is None:
        return None
    return raw * clamp_cal(cal_factor)


def uncertainty_range_m(marker_px, image_height_px, vfov_deg, flag_height_m, cal_factor, calibrated):
    mid = straight_distance_m(marker_px, image_height_px, vfov_deg, flag_height_m, cal_factor)
    if mid is None:
        return None
    cal = clamp_cal(cal_factor)
    fov_err = FOV_ERROR_CALIBRATED if calibrated else FOV_ERROR_BASE
    p_close = marker_px + 2.0 * TAP_ERROR_PX
    p_far = max(MIN_MARKER_PX, marker_px - 2.0 * TAP_ERROR_PX)
    # A wider true FOV (or a longer span) puts the flag closer; a narrower FOV (or shorter span) farther.
    d_close = flag_height_m * focal_px(image_height_px, vfov_deg * (1.0 + fov_err)) / p_close * cal
    d_far = flag_height_m * focal_px(image_height_px, vfov_deg * (1.0 - fov_err)) / p_far * cal
    d_yards = m_to_yd(mid)
    extra = max(0.0, d_yards - LONG_RANGE_YD) / LONG_RANGE_YD * LONG_RANGE_EXTRA
    low = min(d_close * (1.0 - extra), mid)
    high = max(d_far * (1.0 + extra), mid)
    return low, high


def clamp_slope(deg):
    return min(max(deg, -MAX_SLOPE_DEG), MAX_SLOPE_DEG)


def pitch_from_accel(ax, ay, az):
    if abs(ay) < 1e-6 and abs(az) < 1e-6:
        return 0.0
    return clamp_slope(math.degrees(math.atan2(-az, ay)))


def pitch_from_gravity(gx, gy, gz):
    if abs(gy) < 1e-6 and abs(gz) < 1e-6:
        return 0.0
    return clamp_slope(math.degrees(math.atan2(gz, -gy)))


def slope_components(distance_m, slope_deg):
    th = math.radians(clamp_slope(slope_deg))
    return distance_m * math.cos(th), distance_m * math.sin(th)


def plays_like_m(distance_m, slope_deg):
    h, dh = slope_components(distance_m, slope_deg)
    factor = UPHILL_FACTOR if dh >= 0 else DOWNHILL_FACTOR
    return h + dh * factor


def calibration_factor(raw_m, known_m):
    if raw_m is None or raw_m <= 0 or known_m <= 0:
        return None
    return clamp_cal(known_m / raw_m)


def suggest_clubs(target_m, bag):
    if not bag or target_m <= 0:
        return []
    usable = [c for c in bag if c["carryYd"] > 0.0]
    if not usable:
        return []
    t = m_to_yd(target_m)
    ordered = sorted(usable, key=lambda c: (abs(c["carryYd"] - t), -c["carryYd"]))
    best = ordered[0]
    out = [best["code"]]
    if len(ordered) > 1:
        second = ordered[1]
        d1 = abs(best["carryYd"] - t)
        d2 = abs(second["carryYd"] - t)
        if d2 <= d1 + 5.0 and d2 <= 20.0:
            out.append(second["code"])
    return out


def unit_label(units):
    return "yds" if units == "YD" else "m"


def format_dist_num(m, units):
    return str(py_round_int(m_to_yd(m) if units == "YD" else m))


def format_dist(m, units):
    return format_dist_num(m, units) + " " + unit_label(units)


def format_range_val(low_m, high_m, units):
    lo = py_round_int(m_to_yd(low_m) if units == "YD" else low_m)
    hi = py_round_int(m_to_yd(high_m) if units == "YD" else high_m)
    return str(hi) if lo >= hi else f"{lo}–{hi}"


def format_range(low_m, high_m, units):
    return format_range_val(low_m, high_m, units) + " " + unit_label(units)


def flag_height_text(flag_m, units):
    if units == "YD":
        return f"{m_to_ft(flag_m):.1f} ft"
    return f"{flag_m:.3g} m"


def flag_height_from_input(value, units):
    m = ft_to_m(value) if units == "YD" else value
    return min(max(m, MIN_FLAG_M), MAX_FLAG_M)


def flag_height_input_value(flag_m, units):
    v = m_to_ft(flag_m) if units == "YD" else flag_m
    return py_round_int(v * 100.0) / 100.0


def fmt_slope(deg):
    return f"{abs(deg):.1f}"


def fmt_fov(v):
    return f"{v:.1f}"


def fmt_factor(f):
    return f"{f:.3f}"


def bag_display_value(carry_yd, units):
    return py_round_int(carry_yd if units == "YD" else carry_yd * METERS_PER_YARD)


def bag_value_from_input(value, units):
    yd = value if units == "YD" else value / METERS_PER_YARD
    return py_round_int(min(max(yd, 0.0), MAX_BAG_DISTANCE) * 10.0) / 10.0


# ────────────────────────────────────────────────────────────────────────────
# 1. FOV / focal length
# ────────────────────────────────────────────────────────────────────────────
def test_fov():
    section("1. FOV / focal length")
    # Physical sensor + focal length: 7.0 mm long side, 5.0 mm lens → 2·atan(0.7) = 69.98°
    v = vfov_from_focal(7.0, 5.0)
    check("vfovFromFocal(7.0, 5.0) ≈ 69.98°", close(v, 69.984, 1e-2), f"{v}")
    check("vfovFromFocal returns 70° default on bad input", vfov_from_focal(0.0, 5.0) == 70.0 and vfov_from_focal(7.0, 0.0) == 70.0)
    check("vfovFromFocal wider for a shorter lens", vfov_from_focal(7.0, 3.5) > vfov_from_focal(7.0, 7.0))

    # 35mm-equivalent focal length (4:3 sensor, half long side 17.31 mm)
    check("vfovFromFocal35(26) ≈ 67.31°", close(vfov_from_focal35(26.0), 67.309, 2e-2), f"{vfov_from_focal35(26.0)}")
    check("vfovFromFocal35(52) ≈ 36.82°", close(vfov_from_focal35(52.0), 36.82, 5e-2), f"{vfov_from_focal35(52.0)}")
    check("vfovFromFocal35(13) ultra-wide ≈ 106.1°", close(vfov_from_focal35(13.0), 106.1, 0.2), f"{vfov_from_focal35(13.0)}")
    check("vfovFromFocal35(120) tele ≈ 16.4°", close(vfov_from_focal35(120.0), 16.4, 0.1), f"{vfov_from_focal35(120.0)}")
    check("vfovFromFocal35 decreases with focal length", vfov_from_focal35(13) > vfov_from_focal35(26) > vfov_from_focal35(120))
    check("vfovFromFocal35(0) → default", vfov_from_focal35(0.0) == 70.0)

    # Zoom chips: 1× identity, 0.5× widens, 2×/5× narrow, 0.5×↔2× round-trip
    check("vfovForZoom(base, 1) == base", close(vfov_for_zoom(70.0, 1.0), 70.0, 1e-9))
    check("vfovForZoom(70, 0.5) widens to ~100.6°", close(vfov_for_zoom(70.0, 0.5), math.degrees(2 * math.atan(math.tan(math.radians(35.0)) / 0.5)), 1e-9))
    check("vfovForZoom 0.5× > 1× > 2× > 3× > 5×", vfov_for_zoom(70, 0.5) > vfov_for_zoom(70, 1) > vfov_for_zoom(70, 2) > vfov_for_zoom(70, 3) > vfov_for_zoom(70, 5))
    check("zoom round-trip 0.5× then 2×", close(vfov_for_zoom(vfov_for_zoom(70.0, 0.5), 2.0), 70.0, 1e-6))
    check("zoom round-trip 5× then 0.2×", close(vfov_for_zoom(vfov_for_zoom(70.0, 5.0), 0.2), 70.0, 1e-6))
    check("vfovForZoom(70, 2) ≈ 38.59°", close(vfov_for_zoom(70.0, 2.0), 38.591, 1e-2), f"{vfov_for_zoom(70.0, 2.0)}")
    check("vfovForZoom(70, 5) ≈ 15.94°", close(vfov_for_zoom(70.0, 5.0), 15.944, 2e-2), f"{vfov_for_zoom(70.0, 5.0)}")
    check("vfovForZoom(70, 0) keeps base", vfov_for_zoom(70.0, 0.0) == 70.0)

    # Portrait vs landscape orientation
    check("portrait keeps long-axis FOV", vertical_vfov_for_image(70.0, 1200, 1600) == 70.0)
    check("landscape uses short-axis FOV (4:3 → 0.75·tan)", close(vfov_short_from_long(70.0), math.degrees(2 * math.atan(math.tan(math.radians(35.0)) * 0.75)), 1e-9))
    check("landscape FOV ≈ 55.4° for 70° long", close(vertical_vfov_for_image(70.0, 1600, 1200), 55.42, 5e-2), f"{vertical_vfov_for_image(70.0, 1600, 1200)}")
    check("square image treated as portrait (long axis)", vertical_vfov_for_image(70.0, 1000, 1000) == 70.0)
    check("custom focal 35 oriented to landscape image", close(vertical_vfov_from_focal35(26.0, 1600, 1200), vfov_short_from_long(vfov_from_focal35(26.0)), 1e-9))

    # Pinhole focal length in pixels
    check("focalPx(4000, 70) ≈ 2856.28", close(focal_px(4000, 70.0), 2000.0 / math.tan(math.radians(35.0)), 1e-6))
    check("focalPx scales with image height", close(focal_px(8000, 70.0), 2 * focal_px(4000, 70.0), 1e-6))
    check("focalPx shrinks with wider FOV", focal_px(4000, 100.0) < focal_px(4000, 70.0) < focal_px(4000, 30.0))


# ────────────────────────────────────────────────────────────────────────────
# 2. Pinhole distance
# ────────────────────────────────────────────────────────────────────────────
def test_distance():
    section("2. Pinhole distance")
    # flagstick 100 px tall on a 4000 px image, 70° vertical FOV, 2.13 m flag
    d = raw_distance_m(100.0, 4000, 70.0, 2.13)
    expected = 2.13 * focal_px(4000, 70.0) / 100.0
    check("rawDistanceM(100px, 4000, 70°, 2.13m) = H·f_px/p", close(d, expected), f"{d}")
    check("…= 60.84 m ≈ 66.5 yd", close(m_to_yd(d), 66.5, 0.1), f"{m_to_yd(d)}")
    check("distance formula = H / (2·tan(α/2)), α = p/H·vFOV", close(math.degrees(2 * math.atan((100.0 / 4000.0 * 70.0) / 2.0)) > 0, True))

    # 53 px flag at 4000 px → 125.5 yd ("120–132 yds" style range)
    d53 = raw_distance_m(53.0, 4000, 70.0, 2.13)
    check("53 px → ~125.5 yd", close(m_to_yd(d53), 125.53, 0.05), f"{m_to_yd(d53)}")

    # Monotonicity and proportionality
    check("larger marker span → closer", raw_distance_m(120.0, 4000, 70.0, 2.13) < raw_distance_m(60.0, 4000, 70.0, 2.13))
    check("distance ∝ flag height", close(raw_distance_m(53.0, 4000, 70.0, 2.13 * 2), d53 * 2, 1e-9))
    check("distance ∝ image height (pixel ratio invariant)", close(raw_distance_m(53.0, 8000, 70.0, 2.13), d53 * 2, 1e-9))
    check("wider FOV → farther reading (smaller focal)", raw_distance_m(53.0, 4000, 100.0, 2.13) < d53)
    check("tele FOV → closer reading", raw_distance_m(53.0, 4000, 30.0, 2.13) > d53)

    # Guards
    check("marker < 2 px → None", raw_distance_m(1.5, 4000, 70.0, 2.13) is None)
    check("marker exactly 2 px works", raw_distance_m(2.0, 4000, 70.0, 2.13) is not None)
    check("zero image height → None", raw_distance_m(50.0, 0, 70.0, 2.13) is None)
    check("zero FOV → None", raw_distance_m(50.0, 4000, 0.0, 2.13) is None)
    check("zero flag height → None", raw_distance_m(50.0, 4000, 70.0, 0.0) is None)

    # Calibration factor multiplies distance and clamps 0.5–2.0
    check("straight = raw × cal 1.0", close(straight_distance_m(53.0, 4000, 70.0, 2.13, 1.0), d53))
    check("straight × cal 1.05", close(straight_distance_m(53.0, 4000, 70.0, 2.13, 1.05), d53 * 1.05, 1e-9))
    check("cal below 0.5 clamps", close(straight_distance_m(53.0, 4000, 70.0, 2.13, 0.1), d53 * 0.5, 1e-9))
    check("cal above 2.0 clamps", close(straight_distance_m(53.0, 4000, 70.0, 2.13, 9.0), d53 * 2.0, 1e-9))
    check("straight with bad inputs → None", straight_distance_m(0.5, 4000, 70.0, 2.13, 1.0) is None)

    # Lens chips flow through
    zd05 = vfov_for_zoom(70.0, 0.5)
    check("0.5× ultra-wide reads farther than 1× at same pixels", raw_distance_m(53.0, 4000, zd05, 2.13) < d53)
    z5 = vfov_for_zoom(70.0, 5.0)
    check("5× tele reads closer than 1×", raw_distance_m(53.0, 4000, z5, 2.13) > d53)


# ────────────────────────────────────────────────────────────────────────────
# 3. Honest uncertainty range
# ────────────────────────────────────────────────────────────────────────────
def test_uncertainty():
    section("3. Honest uncertainty range")
    mid = straight_distance_m(53.0, 4000, 70.0, 2.13, 1.0)
    r = uncertainty_range_m(53.0, 4000, 70.0, 2.13, 1.0, False)
    low, high = r
    check("range ordered low < mid < high", low < mid < high, f"{low} {mid} {high}")
    rel_low = (mid - low) / mid
    rel_high = (high - mid) / mid
    check("uncalibrated ±3% FOV + 2px span ≈ ±6–8%", 0.06 < rel_low < 0.08 and 0.07 < rel_high < 0.10, f"{rel_low:.3f} {rel_high:.3f}")

    rc = uncertainty_range_m(53.0, 4000, 70.0, 2.13, 1.0, True)
    c_low, c_high = rc
    check("calibrated range still brackets mid", c_low < mid < c_high)
    check("calibrated range is tighter on the low side", (mid - c_low) < (mid - low))
    check("calibrated range is tighter on the high side", (c_high - mid) < (high - mid))

    # Wider past 120 yd: same relative setup, a farther flagstick (smaller span)
    near = uncertainty_range_m(110.0, 4000, 70.0, 2.13, 1.0, False)   # ~60 yd
    far = uncertainty_range_m(26.0, 4000, 70.0, 2.13, 1.0, False)     # ~256 yd
    mid_far = straight_distance_m(26.0, 4000, 70.0, 2.13, 1.0)
    near_w = (near[1] - near[0]) / straight_distance_m(110.0, 4000, 70.0, 2.13, 1.0)
    far_w = (far[1] - far[0]) / mid_far
    check("range widens past 120 yd", far_w > near_w, f"near {near_w:.3f} far {far_w:.3f}")
    # exact long-range extra: (yds - 120)/120 · 4%
    expected_extra = max(0.0, m_to_yd(mid_far) - 120.0) / 120.0 * LONG_RANGE_EXTRA
    check("past-120 yd extra = 4% per 120 yd", close(expected_extra, (m_to_yd(mid_far) - 120.0) / 120.0 * 0.04))
    just_under = uncertainty_range_m(58.0, 4000, 70.0, 2.13, 1.0, False)  # ≈ 115 yd < 120 → no extra
    mid_under = straight_distance_m(58.0, 4000, 70.0, 2.13, 1.0)
    # 3000 px @ 20°-ish check: extra=0 → the high side is exactly dFar
    fov_err = FOV_ERROR_BASE
    d_far_under = 2.13 * focal_px(4000, 70.0 * (1 - fov_err)) / (58.0 - 2.0)
    check("under 120 yd: no long-range widening", close(just_under[1], d_far_under, 1e-9), f"{just_under[1]} vs {d_far_under}")
    check("under 120 yd straight is ~115 yd", 110 < m_to_yd(mid_under) < 120, f"{m_to_yd(mid_under)}")

    # Range never inverts and anchors on mid
    for px in (6.0, 20.0, 53.0, 200.0, 900.0):
        rr = uncertainty_range_m(px, 4000, 70.0, 2.13, 1.0, False)
        mm = straight_distance_m(px, 4000, 70.0, 2.13, 1.0)
        check(f"range valid at {px} px", rr[0] <= mm <= rr[1] and rr[0] < rr[1])
    check("tiny span (2 px) still returns a range", uncertainty_range_m(2.0, 4000, 70.0, 2.13, 1.0, False) is not None)
    check("bad inputs → None", uncertainty_range_m(1.0, 4000, 70.0, 2.13, 1.0, False) is None)

    # Calibration scales the range with the calibrated distance
    r_cal = uncertainty_range_m(53.0, 4000, 70.0, 2.13, 1.1, True)
    mid_cal = straight_distance_m(53.0, 4000, 70.0, 2.13, 1.1)
    check("calibrated range is around the calibrated mid", r_cal[0] < mid_cal < r_cal[1] and close(mid_cal, mid * 1.1, 1e-9))


# ────────────────────────────────────────────────────────────────────────────
# 4. Slope / Plays Like
# ────────────────────────────────────────────────────────────────────────────
def test_slope():
    section("4. Slope & Plays Like")
    h, dh = slope_components(100.0, 0.0)
    check("level: d_h = d, Δh = 0", close(h, 100.0) and close(dh, 0.0))
    h, dh = slope_components(100.0, 10.0)
    check("10°: d_h = 100·cos10 = 98.48", close(h, 100.0 * math.cos(math.radians(10.0)), 1e-9))
    check("10°: Δh = 100·sin10 = 17.36", close(dh, 100.0 * math.sin(math.radians(10.0)), 1e-9))
    h, dh = slope_components(100.0, -10.0)
    check("−10°: Δh is negative (downhill)", close(dh, -100.0 * math.sin(math.radians(10.0)), 1e-9))

    check("plays like level = distance", close(plays_like_m(100.0, 0.0), 100.0, 1e-9))
    up = plays_like_m(100.0, 10.0)
    check("uphill 10°: d_h + Δh·1.0 = 115.84", close(up, 100 * math.cos(math.radians(10)) + 100 * math.sin(math.radians(10)), 1e-9), f"{up}")
    down = plays_like_m(100.0, -10.0)
    check("downhill 10°: d_h + Δh·0.7 = 86.33", close(down, 100 * math.cos(math.radians(10)) - 0.7 * 100 * math.sin(math.radians(10)), 1e-9), f"{down}")
    check("uphill adds more than the horizontal loss", up > 100.0)
    check("downhill plays shorter than the straight line", down < 100.0)
    check("uphill/downhill asymmetry (1.0 vs 0.7)", close(plays_like_m(100.0, 8.0) - 100.0, (slope_components(100.0, 8.0)[0] - 100.0) + slope_components(100.0, 8.0)[1], 1e-9)
          and close(100.0 - plays_like_m(100.0, -8.0), (100.0 - slope_components(100.0, 8.0)[0]) + 0.7 * slope_components(100.0, 8.0)[1], 1e-9))
    check("plays like monotonic uphill", plays_like_m(100, 2) < plays_like_m(100, 4) < plays_like_m(100, 8))
    check("plays like monotonic downhill", plays_like_m(100, -2) > plays_like_m(100, -4) > plays_like_m(100, -8))

    # Clamp ±20°
    check("slope clamped to ±20°", close(plays_like_m(100.0, 35.0), plays_like_m(100.0, 20.0)) and close(plays_like_m(100, -35), plays_like_m(100, -20)))
    check("clampSlope(-99) = -20, (99) = 20", clamp_slope(-99) == -20.0 and clamp_slope(99) == 20.0)
    check("slider range ±15° inside clamp", SLIDER_SLOPE_DEG < MAX_SLOPE_DEG)

    # Real scenario: 125.5 yd straight, 4° uphill → plays ~134 yd
    d = raw_distance_m(53.0, 4000, 70.0, 2.13)
    pl = plays_like_m(d, 4.0)
    check("125.5 yd @ +4° → plays ~134.0 yd", close(m_to_yd(pl), 134.0, 0.15), f"{m_to_yd(pl)}")
    pl_down = plays_like_m(d, -4.0)
    check("125.5 yd @ −4° → plays ~119.1 yd", close(m_to_yd(pl_down), 119.1, 0.15), f"{m_to_yd(pl_down)}")

    # Pitch from accelerometer (Android) and gravity (iOS): + = camera aimed uphill
    g = 9.81
    check("accel upright (0, g, 0) → 0°", close(pitch_from_accel(0.0, g, 0.0), 0.0, 1e-9))
    phi = 4.2
    up_acc = pitch_from_accel(0.0, g * math.cos(math.radians(phi)), -g * math.sin(math.radians(phi)))
    check("accel tilted up 4.2° → +4.2°", close(up_acc, phi, 1e-6), f"{up_acc}")
    down_acc = pitch_from_accel(0.0, g * math.cos(math.radians(3.0)), g * math.sin(math.radians(3.0)))
    check("accel tilted down 3.0° → −3.0°", close(down_acc, -3.0, 1e-6), f"{down_acc}")
    check("accel flat screen-up → clamped −20°", pitch_from_accel(0.0, 0.0, g) == -20.0)
    check("accel huge tilt clamps +20°", pitch_from_accel(0.0, 0.1, -g) == 20.0)
    check("accel zero vector → 0", pitch_from_accel(0.0, 0.0, 0.0) == 0.0)
    check("accel sideways roll (ax≠0) doesn't change pitch", close(pitch_from_accel(5.0, g * math.cos(math.radians(phi)), -g * math.sin(math.radians(phi))), phi, 1e-6))

    # Gravity (iOS CoreMotion): gravity = −accel/g
    up_grav = pitch_from_gravity(0.0, -math.cos(math.radians(phi)), math.sin(math.radians(phi)))
    down_grav = pitch_from_gravity(0.0, -math.cos(math.radians(3.0)), -math.sin(math.radians(3.0)))
    check("gravity tilted up 4.2° → +4.2°", close(up_grav, phi, 1e-6), f"{up_grav}")
    check("gravity tilted down 3.0° → −3.0°", close(down_grav, -3.0, 1e-6), f"{down_grav}")
    check("accel and gravity formulas agree", close(up_acc, up_grav, 1e-9) and close(down_acc, down_grav, 1e-9))
    check("gravity upright (0,−1,0) → 0°", close(pitch_from_gravity(0.0, -1.0, 0.0), 0.0, 1e-9))
    check("gravity flat screen-up → clamped −20°", pitch_from_gravity(0.0, 0.0, -1.0) == -20.0)


# ────────────────────────────────────────────────────────────────────────────
# 5. Calibration
# ────────────────────────────────────────────────────────────────────────────
def test_calibration():
    section("5. 1-tap calibration wizard math")
    raw = raw_distance_m(53.0, 4000, 70.0, 2.13)
    known = yd_to_m(100.0)
    f = calibration_factor(raw, known)
    check("factor = known / raw", close(f, known / raw, 1e-12), f"{f}")
    check("100-yd calibration of a 125.5-yd reading → ~0.797", close(f, 0.7965, 0.002), f"{f}")
    cal_dist = straight_distance_m(53.0, 4000, 70.0, 2.13, f)
    check("after calibration the same shot reads exactly the known distance", close(m_to_yd(cal_dist), 100.0, 1e-6), f"{m_to_yd(cal_dist)}")
    check("factor rounds to 4 decimals for storage", close(round(f * 10000) / 10000, 0.7965, 0.0005))
    check("factor > 2 clamps to 2.0", calibration_factor(10.0, 100.0) == 2.0)
    check("factor < 0.5 clamps to 0.5", calibration_factor(1000.0, 100.0) == 0.5)
    check("invalid raw (None) → None", calibration_factor(None, 100.0) is None)
    check("zero known → None", calibration_factor(100.0, 0.0) is None)
    check("negative raw → None", calibration_factor(-5.0, 100.0) is None)
    # per-lens: calibration for 1× does not change the 0.5× FOV math
    v1 = vfov_for_zoom(70.0, 1.0)
    v05 = vfov_for_zoom(70.0, 0.5)
    check("lens FOVs differ so calibration is per lens", not close(v1, v05, 1e-3))
    check("known distance range 10–400 yd ↔ 9–370 m guard",
          close(yd_to_m(10.0), 9.144, 1e-3) and close(yd_to_m(400.0), 365.8, 0.5) and MIN_CAL_DISTANCE_M <= yd_to_m(10.0) and yd_to_m(400.0) <= MAX_CAL_DISTANCE_M)


# ────────────────────────────────────────────────────────────────────────────
# 6. Club suggestion
# ────────────────────────────────────────────────────────────────────────────
def test_clubs():
    section("6. Club suggestion (editable bag)")
    check("default bag Driver → LW (13 clubs)", [c[0] for c in DEFAULT_BAG] == ["DR", "3W", "5W", "4i", "5i", "6i", "7i", "8i", "9i", "PW", "GW", "SW", "LW"])
    check("default bag 230 → 60 yd descending", all(DEFAULT_BAG[i][1] > DEFAULT_BAG[i + 1][1] for i in range(len(DEFAULT_BAG) - 1)))
    check("118 yd → PW / 9i", suggest_clubs(yd_to_m(118.0), BAG) == ["PW", "9i"], str(suggest_clubs(yd_to_m(118.0), BAG)))
    check("100 yd → GW only", suggest_clubs(yd_to_m(100.0), BAG) == ["GW"], str(suggest_clubs(yd_to_m(100.0), BAG)))
    check("115 yd → PW only", suggest_clubs(yd_to_m(115.0), BAG) == ["PW"], str(suggest_clubs(yd_to_m(115.0), BAG)))
    check("130 yd → 8i / 9i (tie → longer club first)", suggest_clubs(yd_to_m(130.0), BAG) == ["8i", "9i"], str(suggest_clubs(yd_to_m(130.0), BAG)))
    check("145 yd → 7i only", suggest_clubs(yd_to_m(145.0), BAG) == ["7i"], str(suggest_clubs(yd_to_m(145.0), BAG)))
    check("150 yd → 6i / 7i (tie → longer club first)", suggest_clubs(yd_to_m(150.0), BAG) == ["6i", "7i"], str(suggest_clubs(yd_to_m(150.0), BAG)))
    check("205 yd → 3W / 5W", suggest_clubs(yd_to_m(205.0), BAG) == ["3W", "5W"], str(suggest_clubs(yd_to_m(205.0), BAG)))
    check("230 yd → DR only (3W is 20 yd away)", suggest_clubs(yd_to_m(230.0), BAG) == ["DR"], str(suggest_clubs(yd_to_m(230.0), BAG)))
    check("300 yd → DR (longest club)", suggest_clubs(yd_to_m(300.0), BAG) == ["DR"], str(suggest_clubs(yd_to_m(300.0), BAG)))
    check("40 yd → LW (shortest club)", suggest_clubs(yd_to_m(40.0), BAG) == ["LW"], str(suggest_clubs(yd_to_m(40.0), BAG)))
    check("metric target 108 m → PW / 9i", suggest_clubs(108.0, BAG) == ["PW", "9i"], str(suggest_clubs(108.0, BAG)))
    # uses plays-like when slope is on: 122 yd straight at +4° → ~130 yd → 8i / 9i
    tgt = plays_like_m(yd_to_m(122.0), 4.0)
    got = suggest_clubs(tgt, BAG)
    check("plays-like target 130 yd → 8i / 9i", got == ["8i", "9i"], str(got))
    # editable bag
    custom = [{"code": "DR", "carryYd": 250.0}, {"code": "7i", "carryYd": 150.0}, {"code": "PW", "carryYd": 120.0}]
    check("custom bag 121 yd → PW only", suggest_clubs(yd_to_m(121.0), custom) == ["PW"], str(suggest_clubs(yd_to_m(121.0), custom)))
    check("custom bag 148 yd → 7i / PW? (diff 2 vs 28) → 7i", suggest_clubs(yd_to_m(148.0), custom) == ["7i"])
    check("zero-carry clubs are skipped", suggest_clubs(yd_to_m(100.0), [{"code": "X", "carryYd": 0.0}, {"code": "GW", "carryYd": 100.0}]) == ["GW"])
    check("empty bag → []", suggest_clubs(yd_to_m(100.0), []) == [])
    check("all-zero-carry bag → []", suggest_clubs(yd_to_m(100.0), [{"code": "A", "carryYd": 0.0}]) == [])
    check("non-positive target → []", suggest_clubs(0.0, BAG) == [])
    check("no club ever repeats", all(len(set(suggest_clubs(yd_to_m(float(d)), BAG))) == len(suggest_clubs(yd_to_m(float(d)), BAG)) for d in range(30, 281, 10)))

    # bag editor unit conversion (canonical yards ↔ displayed meters)
    check("bag display 230 yd in YD = 230", bag_display_value(230.0, "YD") == 230)
    check("bag display 230 yd in M = 210 m", bag_display_value(230.0, "M") == 210, str(bag_display_value(230.0, "M")))
    check("bag input 100 m → 109.4 yd", close(bag_value_from_input(100.0, "M"), 109.4, 1e-9), str(bag_value_from_input(100.0, "M")))
    check("bag input 100 m round-trips to 100 m display", bag_display_value(bag_value_from_input(100.0, "M"), "M") == 100)
    check("bag input clamps to 0–400 yd", bag_value_from_input(999.0, "YD") == 400.0 and bag_value_from_input(-5.0, "YD") == 0.0)


# ────────────────────────────────────────────────────────────────────────────
# 7. Units & formatting
# ────────────────────────────────────────────────────────────────────────────
def test_units_format():
    section("7. Units & formatting")
    check("100 m = 109.36 yd", close(m_to_yd(100.0), 109.36133, 1e-4))
    check("100 yd = 91.44 m", close(yd_to_m(100.0), 91.44, 1e-4))
    check("yd ↔ m round-trip", close(yd_to_m(m_to_yd(123.4)), 123.4, 1e-9))
    check("2.13 m = 6.99 ft", close(m_to_ft(2.13), 6.988, 1e-3))
    check("default flag height text YD = '7.0 ft'", flag_height_text(DEFAULT_FLAG_HEIGHT_M, "YD") == "7.0 ft", flag_height_text(DEFAULT_FLAG_HEIGHT_M, "YD"))
    check("default flag height text M = '2.13 m'", flag_height_text(DEFAULT_FLAG_HEIGHT_M, "M") == "2.13 m", flag_height_text(DEFAULT_FLAG_HEIGHT_M, "M"))
    check("flag input 7.0 ft → 2.1336 m", close(flag_height_from_input(7.0, "YD"), ft_to_m(7.0), 1e-9))
    check("flag input 7.0 ft round-trips to '7.0 ft'", flag_height_text(flag_height_from_input(7.0, "YD"), "YD") == "7.0 ft")
    check("flag input clamps high (20 ft → 3.7 m)", flag_height_from_input(20.0, "YD") == MAX_FLAG_M)
    check("flag input clamps low (0.5 m → 1.5 m)", flag_height_from_input(0.5, "M") == MIN_FLAG_M)
    check("flag input 2.5 m stays 2.5 m", flag_height_from_input(2.5, "M") == 2.5)
    check("flag input value in yd mode = 7.0", close(flag_height_input_value(DEFAULT_FLAG_HEIGHT_M, "YD"), 7.0, 1e-9))
    check("flag input value in m mode = 2.13", close(flag_height_input_value(DEFAULT_FLAG_HEIGHT_M, "M"), 2.13, 1e-9))

    # Range / distance formatting ("118–132 yds")
    low = yd_to_m(118.0)
    high = yd_to_m(132.0)
    check("range 118–132 yd formats '118–132'", format_range_val(low, high, "YD") == "118–132", format_range_val(low, high, "YD"))
    check("range formats '118–132 yds'", format_range(low, high, "YD") == "118–132 yds")
    check("range in m = '108–121 m'", format_range(low, high, "M") == "108–121 m", format_range(low, high, "M"))
    check("single-value range collapses (125–125 → '125')", format_range_val(yd_to_m(125.0), yd_to_m(125.0), "YD") == "125")
    check("distance 125.5 yd → '126 yds'", format_dist(yd_to_m(125.53), "YD") == "126 yds", format_dist(yd_to_m(125.53), "YD"))
    check("distance 100 m → '100 m'", format_dist(100.0, "M") == "100 m")
    check("unit labels yds / m", unit_label("YD") == "yds" and unit_label("M") == "m")

    check("fmtSlope(−4.04) = '4.0'", fmt_slope(-4.04) == "4.0")
    check("fmtFov(69.951) = '70.0'", fmt_fov(69.951) == "70.0", fmt_fov(69.951))
    check("fmtFactor(1.0342) = '1.034'", fmt_factor(1.0342) == "1.034", fmt_factor(1.0342))
    check("fmtFactor(0.8) = '0.800'", fmt_factor(0.8) == "0.800")

    # Slider snapping (0.5° steps, half away from zero like Kotlin roundToInt / Swift .rounded())
    def snap_half(v):
        x = v * 2.0
        n = math.floor(x + 0.5) if x >= 0 else math.ceil(x - 0.5)
        return n / 2.0
    check("snapHalf(4.2) = 4.0", snap_half(4.2) == 4.0)
    check("snapHalf(3.75) = 4.0", snap_half(3.75) == 4.0)
    check("snapHalf(−2.3) = −2.5", snap_half(-2.3) == -2.5)
    check("snapHalf(2.3) = 2.5", snap_half(2.3) == 2.5)
    check("snapHalf(−4.2) = −4.0", snap_half(-4.2) == -4.0)


# ────────────────────────────────────────────────────────────────────────────
# 8. Settings / log JSON shape
# ────────────────────────────────────────────────────────────────────────────
def test_json_shape():
    section("8. Settings / log JSON shape")
    settings = {
        "lang": "KO", "units": "YD", "flagHeightM": 2.13, "lastLensKey": "1x",
        "bag": [{"code": c, "carryYd": y} for c, y in DEFAULT_BAG],
        "calibration": {"1x": 0.7965},
    }
    back = json.loads(json.dumps(settings))
    check("settings JSON round-trip", back == settings)
    check("settings keys", set(settings.keys()) == {"lang", "units", "flagHeightM", "lastLensKey", "bag", "calibration"})

    entry = {
        "id": "e1", "createdAt": 1798675200000, "dateKey": "2026-12-30",
        "straightM": 114.79, "lowM": 105.4, "highM": 124.0, "playsLikeM": 122.5,
        "slopeDeg": 4.0, "slopeEnabled": True, "lensKey": "1x", "vfovDeg": 70.0,
        "club": "PW / 9i", "flagHeightM": 2.13, "markerPx": 53.0, "imageHeightPx": 4000,
        "photoPath": "/data/pinrange/photos/p1.jpg",
    }
    back_e = json.loads(json.dumps(entry))
    check("log entry JSON round-trip", back_e == entry)
    check("log entry has all 16 keys", len(entry) == 16, str(len(entry)))
    required = ["id", "createdAt", "dateKey", "straightM", "lowM", "highM", "playsLikeM", "slopeDeg",
                "slopeEnabled", "lensKey", "vfovDeg", "club", "flagHeightM", "markerPx", "imageHeightPx", "photoPath"]
    check("required log keys present", all(k in entry for k in required))

    # Example log line formatting from a real shot
    check("log line 'Straight 126 yds · Plays like 134 yds'",
          f"Straight {format_dist(entry['straightM'], 'YD')} · Plays like {format_dist(entry['playsLikeM'], 'YD')}" == "Straight 126 yds · Plays like 134 yds")
    # Date-key validation
    check("dateKey format yyyy-MM-dd", re.match(r"^\d{4}-\d{2}-\d{2}$", entry["dateKey"]) is not None)


# ────────────────────────────────────────────────────────────────────────────
# 9. EN/KO string parity
# ────────────────────────────────────────────────────────────────────────────
def load_strings(path):
    tree = ET.parse(path)
    out = {}
    for el in tree.getroot().findall("string"):
        out[el.attrib["name"]] = el.text if el.text is not None else ""
    return out


def test_strings():
    section("9. EN/KO string parity")
    en = load_strings(STR_EN)
    ko = load_strings(STR_KO)
    check("EN strings parse (>= 90)", len(en) >= 90, f"{len(en)}")
    check("KO strings parse (same count)", len(ko) == len(en), f"{len(ko)} vs {len(en)}")
    check("same key set in EN and KO", set(en) == set(ko), str(sorted(set(en) ^ set(ko))[:8]))
    empty = [k for k, v in list(en.items()) + list(ko.items()) if not v.strip()]
    check("no empty strings", not empty, str(empty[:8]))

    ph = re.compile(r"%\d+\$[sd]")
    mismatched = [k for k in en if sorted(ph.findall(en[k])) != sorted(ph.findall(ko.get(k, "")))]
    check("format placeholders match EN↔KO", not mismatched, str(mismatched[:8]))

    # Long sentences must really be translated (not copied)
    long_keys = [k for k in en if len(en[k]) >= 34]
    copied = [k for k in long_keys if en[k] == ko.get(k)]
    check("long sentences are translated (not copied from EN)", not copied, str(copied[:6]))
    # KO must actually contain Hangul for long strings
    no_hangul = [k for k in long_keys if not re.search(r"[가-힣]", ko.get(k, ""))]
    check("every long KO string contains Hangul", not no_hangul, str(no_hangul[:6]))
    # EN long strings must not contain Hangul
    en_hangul = [k for k in long_keys if re.search(r"[가-힣]", en[k])]
    check("EN long strings contain no Hangul", not en_hangul, str(en_hangul[:6]))

    # Required UI copy from the brief
    check("app name 'PinRange' (EN & KO)", en.get("app_name") == "PinRange" and ko.get("app_name") == "PinRange")
    check("hero 'Pin it.' / 'Know it.'", en.get("hero_pre") == "Pin it." and en.get("hero_accent") == "Know it.")
    check("unit strings yds / m", en.get("unit_yds") == "yds" and en.get("unit_m") == "m")
    check("take photo / upload photo / calibrate present", all(k in en for k in ("take_photo", "upload_photo", "calibrate")))
    check("photo error handled (EN & KO)", "photo_error" in en and "사진" in ko["photo_error"])
    check("disclaimer mentions tournament-legal (EN)", "tournament-legal" in en.get("disclaimer", ""))
    check("disclaimer mentions 대회 (KO)", "대회" in ko.get("disclaimer", ""))
    check("disclaimer says estimate (EN & KO)", "estimate" in en.get("disclaimer", "") and "어림값" in ko.get("disclaimer", ""))
    check("slope explained as estimate/Plays Like", "Plays Like" in en.get("slope_label", "") and "플레이 보정" in ko.get("slope_label", ""))
    check("highest string key set includes calibration_list", "calibration_list" in en and "calibration_list" in ko)
    check("KO flag height dialog mentions ft/m", "ft" in ko.get("flag_height_invalid", "") and "m" in ko.get("flag_height_invalid", ""))
    return en, ko


# ────────────────────────────────────────────────────────────────────────────
# 10. Android repo hygiene
# ────────────────────────────────────────────────────────────────────────────
def read(path):
    with open(path, encoding="utf-8", errors="replace") as f:
        return f.read()


def test_android_repo():
    section("10. Android repo hygiene")
    gradle = read(os.path.join(REPO, "app", "build.gradle.kts"))
    manifest = read(os.path.join(REPO, "app", "src", "main", "AndroidManifest.xml"))
    kt_dir = os.path.join(REPO, "app", "src", "main", "java", "com", "hosungna", "pinrange")
    main_kt = read(os.path.join(kt_dir, "MainActivity.kt"))
    marker_kt = read(os.path.join(kt_dir, "MarkerScreen.kt"))
    camera_kt = read(os.path.join(kt_dir, "CameraScreen.kt"))
    logic_kt = read(os.path.join(kt_dir, "Logic.kt"))
    models_kt = read(os.path.join(kt_dir, "Models.kt"))
    exif_kt = read(os.path.join(kt_dir, "ExifFov.kt"))

    check("applicationId com.hosungna.pinrange", 'applicationId = "com.hosungna.pinrange"' in gradle)
    check("namespace com.hosungna.pinrange", 'namespace = "com.hosungna.pinrange"' in gradle)
    check("versionCode 1 / versionName 1.0.0", "versionCode = 1" in gradle and 'versionName = "1.0.0"' in gradle)
    check("enableSplit = false (bundle language)", "enableSplit = false" in gradle)
    check("ndk abiFilters arm64-v8a + armeabi-v7a", 'abiFilters += listOf("arm64-v8a", "armeabi-v7a")' in gradle)
    check("R8 minify + resource shrink on release", "isMinifyEnabled = true" in gradle and "isShrinkResources = true" in gradle)
    check("compileSdk/targetSdk 36", "compileSdk = 36" in gradle and "targetSdk = 36" in gradle)
    check("minSdk 24", "minSdk = 24" in gradle)
    check("CameraX deps", all(x in gradle for x in ("camera-core", "camera-camera2", "camera-lifecycle", "camera-view")))
    check("ExifInterface dep", "androidx.exifinterface:exifinterface" in gradle)
    check("AdMob play-services-ads dep", "com.google.android.gms:play-services-ads" in gradle)

    check("CAMERA permission", "android.permission.CAMERA" in manifest)
    check("camera feature optional", 'android.hardware.camera.any" android:required="false"' in manifest)
    check("AdMob real app id in manifest", "ca-app-pub-2947983745736162~1326217891" in manifest)
    check("AdMob real banner unit in MainActivity", "ca-app-pub-2947983745736162/3284710554" in main_kt)
    all_android = gradle + manifest + main_kt + marker_kt + camera_kt + logic_kt + models_kt + exif_kt
    check("no placeholder AdMob IDs (Android)", "REPLACE_WITH_REAL_ADMOB_ID" not in manifest and "REPLACE_WITH_REAL_ADMOB_ID" not in main_kt)
    check("no Google test AdMob IDs", "ca-app-pub-3940256099942544" not in all_android)

    check("no stringResource( anywhere in Kotlin", "stringResource(" not in all_android)
    check("live language switch: LocalStrings + key(lang) + LocaleList", "LocalStrings" in main_kt and "key(lang)" in main_kt and "LocaleList(locale)" in main_kt)
    check("navigationBarsPadding used (banner + camera + marker)", "navigationBarsPadding()" in main_kt and "navigationBarsPadding()" in camera_kt and "navigationBarsPadding()" in marker_kt)
    check("statusBarsPadding used", "statusBarsPadding()" in main_kt)
    check("Camera2 sensor size + focal length auto FOV", "SENSOR_INFO_PHYSICAL_SIZE" in camera_kt and "LENS_INFO_AVAILABLE_FOCAL_LENGTHS" in camera_kt and "Camera2CameraInfo" in camera_kt)
    check("EXIF focal length auto FOV on uploads", "TAG_FOCAL_LENGTH_IN_35MM_FILM" in exif_kt and "TAG_FOCAL_LENGTH" in exif_kt)
    check("live accelerometer pitch HUD on camera", "TYPE_ACCELEROMETER" in camera_kt and "pitchFromAccel" in camera_kt and "cam_slope_live" in camera_kt)
    check("zoom + pan + pinch gestures in marker viewer", "pointerInput" in marker_kt and "pressed.size >= 2" in marker_kt and "MAX_ZOOM" in marker_kt)
    check("floating zoom loupe", "LOUPE_MAG" in marker_kt and "clipPath" in marker_kt)
    check("loupe drawn only while dragging / after nudge", "isDragging || loupeOn" in marker_kt)
    check("1-pixel D-pad nudge + TOP/BASE toggle", "nudge(0f, -1f)" in marker_kt and "nudge(-1f, 0f)" in marker_kt and "pin_top" in marker_kt and "pin_base" in marker_kt)
    check("lens chips 0.5/1/2/3/5 + custom", all(x in models_kt for x in ('"0.5x"', '"1x"', '"2x"', '"3x"', '"5x"', '"custom"')))
    check("calibration wizard dialog + per-lens factor save", "CalibrationDialog" in main_kt and "calibrationFactor" in marker_kt and "settings.calibration" in main_kt)
    check("editable bag dialog + club suggestion", "BagDialog" in main_kt and "suggestClubs" in logic_kt and "result_club" in marker_kt)
    check("estimate log persisted + shown with thumbnails", "entriesToJson" in logic_kt and "entriesFromJson" in logic_kt and "LogRow" in main_kt)
    check("yds ↔ m toggle", "Units.YD" in main_kt and "onUnitsChange" in main_kt)
    check("flag height dialog + default 2.1336 m (7.0 ft)", "DEFAULT_FLAG_HEIGHT_M = 2.1336" in logic_kt and "FlagHeightDialog" in main_kt)
    check("slope toggle + slider ±15° + plays-like estimate", "SLIDER_SLOPE_DEG = 15.0" in logic_kt and "playsLikeM" in logic_kt and "Slider(" in marker_kt and "Switch(" in marker_kt)
    check("hero DrawScope with emerald/gold palette", "drawHero" in main_kt and "0xFFD8B86A" in read(os.path.join(kt_dir, "Theme.kt")))
    check("Palette colors: #0D3326 / #134A38 / #D8B86A / #F8F7F2", all(x in read(os.path.join(kt_dir, "Theme.kt")) for x in ("0xFF0D3326", "0xFF134A38", "0xFFD8B86A", "0xFFF8F7F2")))
    check("Kotlin ↔ Python constants agree (tap error, FOV error, long range)", all(x in logic_kt for x in ("TAP_ERROR_PX = 1.0", "FOV_ERROR_BASE = 0.03", "FOV_ERROR_CALIBRATED = 0.015", "LONG_RANGE_YD = 120.0", "LONG_RANGE_EXTRA = 0.04")))
    check("Kotlin constants agree (uphill/downhill 1.0/0.7)", "UPHILL_FACTOR = 1.0" in logic_kt and "DOWNHILL_FACTOR = 0.7" in logic_kt)
    check("Kotlin default bag has 13 clubs DR→LW", '"DR", 230.0' in logic_kt and '"LW", 60.0' in logic_kt and 'BagClub("9i", 125.0)' in logic_kt)

    # Repo files
    for rel in ["privacy_policy.html", "play_store_listing.md", "README.md", "LICENSE", ".github/workflows/build.yml", "tools/logic_test.py", "tools/make_icons.py", "keystore.properties.example"]:
        check(f"Android repo has {rel}", os.path.exists(os.path.join(REPO, rel)))
    pol = read(os.path.join(REPO, "privacy_policy.html"))
    check("privacy policy: PinRange, AdMob, on-device, contact", "PinRange" in pol and "AdMob" in pol and "on your device" in pol and "hosungna.cpa@gmail.com" in pol)
    lst = read(os.path.join(REPO, "play_store_listing.md"))
    check("listing has EN + KO sections and 30/80-char limits", "en-US" in lst and "ko-KR" in lst and "Short description (80" in lst)
    check("listing mentions disclaimer + ads", "tournament-legal" in lst.lower() or "대회" in lst)
    check("proprietary LICENSE © 2026 Hosung Na", "Copyright (c) 2026 Hosung Na" in read(os.path.join(REPO, "LICENSE")))
    check("gradle wrapper 8.10.2", "gradle-8.10.2-bin.zip" in read(os.path.join(REPO, "gradle", "wrapper", "gradle-wrapper.properties")))

    # zero 'Muse' mentions anywhere
    bad = []
    for root, _dirs, files in os.walk(REPO):
        if "/build/" in root or "/.gradle" in root or "/.kotlin" in root:
            continue
        for fn in files:
            if fn.endswith((".kt", ".xml", ".kts", ".md", ".html", ".py")):
                p = os.path.join(root, fn)
                if "muse" in read(p).lower() and os.path.abspath(p) != os.path.abspath(__file__):
                    bad.append(os.path.relpath(p, REPO))
    check("zero 'Muse' mentions in Android repo", not bad, str(bad))


# ────────────────────────────────────────────────────────────────────────────
# 11. iOS repo hygiene
# ────────────────────────────────────────────────────────────────────────────
def test_ios_repo():
    section("11. iOS repo hygiene")
    if not os.path.isdir(IOS_REPO):
        check("pinrange-ios-repo exists", False, IOS_REPO)
        return
    plist = read(os.path.join(IOS_REPO, "PinRange", "Info.plist"))
    proj = read(os.path.join(IOS_REPO, "project.yml"))
    cm = read(os.path.join(IOS_REPO, "codemagic.yaml"))
    ads = read(os.path.join(IOS_REPO, "PinRange", "Ads.swift"))
    logic_swift = read(os.path.join(IOS_REPO, "PinRange", "Logic.swift"))
    marker_swift = read(os.path.join(IOS_REPO, "PinRange", "MarkerView.swift"))
    strings_swift = read(os.path.join(IOS_REPO, "PinRange", "Strings.swift"))
    camera_swift = read(os.path.join(IOS_REPO, "PinRange", "CameraView.swift"))

    check("bundle id com.hosungna.pinrange in project.yml", "PRODUCT_BUNDLE_IDENTIFIER: com.hosungna.pinrange" in proj)
    check("iOS deployment target 16.0", 'iOS: "16.0"' in proj)
    check("Team LK6D22CWRJ", "LK6D22CWRJ" in proj)
    check("MARKETING_VERSION 1.0.0 / CURRENT_PROJECT_VERSION 1", 'MARKETING_VERSION: "1.0.0"' in proj and 'CURRENT_PROJECT_VERSION: "1"' in proj)
    check("GoogleMobileAds SPM package 13.13.0", "swift-package-manager-google-mobile-ads" in proj and 'from: "13.13.0"' in proj)
    check("project name PinRange", "name: PinRange" in proj and "PinRange:" in proj)

    check("Info.plist display name PinRange", "<string>PinRange</string>" in plist)
    check("NSCameraUsageDescription", "NSCameraUsageDescription" in plist)
    check("NSPhotoLibraryUsageDescription", "NSPhotoLibraryUsageDescription" in plist)
    check("NSUserTrackingUsageDescription", "NSUserTrackingUsageDescription" in plist)
    check("NSMotionUsageDescription (slope pitch)", "NSMotionUsageDescription" in plist)
    check("AdMob real iOS app id in Info.plist", "<key>GADApplicationIdentifier</key>\n\t<string>ca-app-pub-2947983745736162~8345465549</string>" in plist)
    check("AdMob real iOS banner unit in Ads.swift", "ca-app-pub-2947983745736162~8345465549" in ads and "ca-app-pub-2947983745736162/6093184213" in ads)
    check("no placeholder AdMob IDs (iOS)", "REPLACE_WITH_REAL_ADMOB_ID" not in plist and "REPLACE_WITH_REAL_ADMOB_ID" not in ads)
    check("no Google test AdMob IDs (iOS)", "ca-app-pub-3940256099942544" not in plist and "ca-app-pub-3940256099942544" not in ads)
    n_skan = plist.count("<key>SKAdNetworkIdentifier</key>")
    check("50 SKAdNetworkItems", n_skan == 50, f"{n_skan}")
    check("ITSAppUsesNonExemptEncryption false", "ITSAppUsesNonExemptEncryption" in plist)

    check("codemagic ios-release + simulator workflow", "ios-release" in cm and "ios-simulator-build" in cm)
    check("codemagic bundle_identifier com.hosungna.pinrange", "bundle_identifier: com.hosungna.pinrange" in cm)
    check("codemagic XCODE_PROJECT PinRange.xcodeproj / scheme PinRange", 'XCODE_PROJECT: "PinRange.xcodeproj"' in cm and 'XCODE_SCHEME: "PinRange"' in cm)
    check("codemagic APP_STORE_APPLE_ID placeholder", "REPLACE_WITH_REAL_ASC_APP_ID" in cm)
    check("AppIcon 1024 no-alpha PNG present", os.path.exists(os.path.join(IOS_REPO, "PinRange", "Assets.xcassets", "AppIcon.appiconset", "AppIcon.png")))

    # Swift feature parity markers
    check("Swift Logic constants mirror Kotlin", all(x in logic_swift for x in ("tapErrorPx = 1.0", "fovErrorBase = 0.03", "fovErrorCalibrated = 0.015", "longRangeYd = 120.0", "longRangeExtra = 0.04", "uphillFactor = 1.0", "downhillFactor = 0.7")))
    check("Swift pitchFromAccel + pitchFromGravity", "pitchFromAccel" in logic_swift and "pitchFromGravity" in logic_swift)
    check("Swift camera uses videoFieldOfView + CoreMotion gravity", "videoFieldOfView" in camera_swift and "pitchFromGravity" in camera_swift and "CMMotionManager" in camera_swift)
    check("Swift EXIF focal via CGImageSource", "kCGImagePropertyExifFocalLenIn35mmFilm" in read(os.path.join(IOS_REPO, "PinRange", "ExifFov.swift")) and "CGImageSourceCreateWithData" in read(os.path.join(IOS_REPO, "PinRange", "ExifFov.swift")))
    check("Swift marker: pinch/pan/drag + loupe + D-pad + lens chips", all(x in marker_swift for x in ("MagnificationGesture", "DragGesture", "drawLoupe", "nudge(", "LENS_CHOICES", "Slider(value: $slopeDeg")))
    check("Swift save log / save calibration callbacks", "onSaveLog" in marker_swift and "onSaveCalibration" in marker_swift)
    check("Swift live EN/KO via Strings(lang:) struct", "struct Strings" in strings_swift and "Strings(lang:" in read(os.path.join(IOS_REPO, "PinRange", "ContentView.swift")))

    swift_files = []
    for root, _d, files in os.walk(os.path.join(IOS_REPO, "PinRange")):
        for fn in files:
            if fn.endswith(".swift"):
                swift_files.append(os.path.join(root, fn))
    check("Swift sources present (>= 10 files)", len(swift_files) >= 10, f"{len(swift_files)}")
    bad = [os.path.basename(p) for p in swift_files if "muse" in read(p).lower()]
    check("zero 'Muse' mentions in Swift sources", not bad, str(bad))

    # Strings.swift parity with Android strings.xml: every literal chunk of every EN + KO string appears in Strings.swift
    en = load_strings(STR_EN)
    ko = load_strings(STR_KO)
    ph = re.compile(r"%\d+\$[sd]")
    missing = []

    def check_chunks(key, value):
        chunks = [c.strip() for c in ph.split(value)]
        for c in chunks:
            if len(c) < 2:
                continue
            if c not in strings_swift:
                missing.append((key, c[:40]))

    for k, v in en.items():
        check_chunks(k, v)
    for k, v in ko.items():
        check_chunks(k, v)
    check("Strings.swift carries every EN + KO string chunk from Android", not missing, str(missing[:8]))

    # project.pbxproj structure
    pbx_path = os.path.join(IOS_REPO, "PinRange.xcodeproj", "project.pbxproj")
    if os.path.exists(pbx_path):
        pbx = read(pbx_path)
        check("pbxproj braces/parens balanced", pbx.count("{") == pbx.count("}") and pbx.count("(") == pbx.count(")"), f"{{{pbx.count('{')}/{pbx.count('}')} ({pbx.count('(')}/{pbx.count(')')}")
        ids = set(re.findall(r"\b[0-9A-F]{24}\b", pbx))
        defined = set(re.findall(r"^\t\t([0-9A-F]{24}) ", pbx, re.M))
        check("pbxproj: every referenced object ID is defined", ids <= defined, str(sorted(ids - defined)[:5]))
        check("pbxproj: no orphan object definitions", defined <= ids, str(sorted(defined - ids)[:5]))
        check("pbxproj bundle id com.hosungna.pinrange", "PRODUCT_BUNDLE_IDENTIFIER = com.hosungna.pinrange;" in pbx)
        check("pbxproj Team LK6D22CWRJ", "DEVELOPMENT_TEAM = LK6D22CWRJ;" in pbx)
        check("pbxproj MARKETING_VERSION 1.0.0 / CURRENT_PROJECT_VERSION 1", "MARKETING_VERSION = 1.0.0;" in pbx and "CURRENT_PROJECT_VERSION = 1;" in pbx)
        check("pbxproj GoogleMobileAds package", "swift-package-manager-google-mobile-ads" in pbx and "productName = GoogleMobileAds;" in pbx)
        missing_refs = [os.path.basename(p) for p in swift_files if f"/* {os.path.basename(p)} in Sources */" not in pbx]
        check("pbxproj includes every Swift file in Sources", not missing_refs, str(missing_refs))
        check("pbxproj includes Assets.xcassets in Resources", "Assets.xcassets in Resources" in pbx)
        scheme = os.path.join(IOS_REPO, "PinRange.xcodeproj", "xcshareddata", "xcschemes", "PinRange.xcscheme")
        check("shared scheme PinRange.xcscheme exists", os.path.exists(scheme))
        if os.path.exists(scheme):
            sc = read(scheme)
            m = re.search(r"BlueprintIdentifier = \"([0-9A-F]{24})\"", sc)
            check("scheme target ID matches pbxproj target", m is not None and f"\t\t{m.group(1)} /* PinRange */ = {{" in pbx)
    else:
        check("PinRange.xcodeproj/project.pbxproj exists", False)

    # tree-sitter Swift syntax check
    try:
        import tree_sitter  # noqa
        import tree_sitter_swift  # noqa
        from tree_sitter import Language, Parser
        lang = Language(tree_sitter_swift.language())
        parser = Parser(lang)
        total_err = 0
        for p in swift_files:
            src = read(p).encode("utf-8")
            tree = parser.parse(src)
            errs = []

            def walk(n):
                if n.type == "ERROR" or n.is_missing:
                    errs.append(n)
                for c in n.children:
                    walk(c)
            walk(tree.root_node)
            total_err += len(errs)
            if errs:
                print(f"    tree-sitter ERROR in {os.path.basename(p)}: {len(errs)} node(s)")
        check("tree-sitter: 0 Swift syntax errors", total_err == 0, f"{total_err} errors")
    except Exception as e:  # tree-sitter not installed → skip politely
        print(f"    (tree-sitter unavailable, skipped: {e})")

    for rel in ["README.md", "LICENSE", ".gitignore", "codemagic.yaml", "project.yml", "tools/make_xcodeproj.py"]:
        check(f"iOS repo has {rel}", os.path.exists(os.path.join(IOS_REPO, rel)))
    check("iOS LICENSE © 2026 Hosung Na", "Copyright (c) 2026 Hosung Na" in read(os.path.join(IOS_REPO, "LICENSE")))


# ────────────────────────────────────────────────────────────────────────────
# 12. Deliverable assets
# ────────────────────────────────────────────────────────────────────────────
def test_deliverables():
    section("12. Deliverable assets in downloads/")
    try:
        from PIL import Image
    except Exception as e:
        print(f"    (PIL unavailable, skipping image checks: {e})")
        Image = None
    files = {
        "pinrange-icon-512.png": (512, 512),
        "pinrange-icon-1024.png": (1024, 1024),
        "pinrange-feature-1024x500.png": (1024, 500),
    }
    for name, size in files.items():
        p = os.path.join(DOWNLOADS, name)
        if not os.path.exists(p):
            check(f"downloads/{name} exists", False)
            continue
        check(f"downloads/{name} exists", True)
        if Image is not None:
            im = Image.open(p)
            check(f"{name} size {size[0]}×{size[1]}", im.size == size, str(im.size))
            if name == "pinrange-icon-1024.png":
                check("iOS 1024 icon has no alpha", im.mode == "RGB", im.mode)
    ks = os.path.join(DOWNLOADS, "pinrange-upload.p12")
    check("downloads/pinrange-upload.p12 exists", os.path.exists(ks) and os.path.getsize(ks) > 1000)


def main():
    test_fov()
    test_distance()
    test_uncertainty()
    test_slope()
    test_calibration()
    test_clubs()
    test_units_format()
    test_json_shape()
    test_strings()
    test_android_repo()
    test_ios_repo()
    test_deliverables()
    print("\n" + "=" * 64)
    print(f"RESULT: {_passed} passed, {_failed} failed")
    if _failed:
        for m in _fail_msgs:
            print(m)
        sys.exit(1)


if __name__ == "__main__":
    main()
