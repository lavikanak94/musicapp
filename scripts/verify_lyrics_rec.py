#!/usr/bin/env python3
"""
Automated Android screen-recording verification script for MochyAndroid synced lyrics.

Usage:
  python3 scripts/verify_lyrics_rec.py [--duration 15] [--out /tmp/mochy_lyrics_verify.mp4]

Checks (all geometry detected dynamically from horizontal luminance projections):
  1. Pre-trace: row #2 must not start sweeping white > 1 frame before scroll starts.
  2. Scroll-snap: no single frame may jump > 20% of row spacing while neighbors are near 0.
  3. Baseline-lift: bright-white lit ink must not sit > 1.5 px higher than adjacent dim-gray ink.
  4. Sweep cadence: active sweeping line must not freeze >= 3 consecutive frames (60 fps).
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from typing import Any

import numpy as np

PKG = "com.mochy.android"
DEVICE_MP4 = "/sdcard/mochy_lyrics_verify.mp4"


def run_cmd(cmd: list[str], check: bool = True, timeout: int | None = None) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, text=True, capture_output=True, check=check, timeout=timeout)


def ensure_authorized_device() -> str:
    res = run_cmd(["adb", "devices", "-l"], check=True)
    devices = []
    for line in res.stdout.splitlines()[1:]:
        parts = line.strip().split()
        if len(parts) >= 2 and parts[1] == "device":
            devices.append(parts[0])
    if not devices:
        print("ERROR: No authorized adb device connected.", file=sys.stderr)
        print(res.stdout, file=sys.stderr)
        sys.exit(2)
    return devices[0]


def parse_gfxinfo_stats(text: str) -> dict[str, Any]:
    stats: dict[str, Any] = {
        "total_frames": 0,
        "janky_frames": 0,
        "jank_pct": 0.0,
        "p50_ms": None,
        "p90_ms": None,
        "p95_ms": None,
        "p99_ms": None,
    }
    m = re.search(r"Total frames rendered:\s*(\d+)", text)
    if m:
        stats["total_frames"] = int(m.group(1))
    m = re.search(r"Janky frames:\s*(\d+)\s*\(([\d.]+)%\)", text)
    if m:
        stats["janky_frames"] = int(m.group(1))
        stats["jank_pct"] = float(m.group(2))
    for key, label in [("p50_ms", "50th"), ("p90_ms", "90th"), ("p95_ms", "95th"), ("p99_ms", "99th")]:
        m = re.search(rf"{label} percentile:\s*(\d+)ms", text)
        if m:
            stats[key] = int(m.group(1))
    return stats


def record_screen(duration: int, out_path: str) -> dict[str, Any]:
    run_cmd(["adb", "shell", "rm", "-f", DEVICE_MP4], check=False)
    run_cmd(["adb", "shell", "dumpsys", "gfxinfo", PKG, "reset"], check=False)

    print(f"Recording {duration}s screen video from device -> {out_path} ...")
    rec_res = run_cmd(
        ["adb", "shell", "screenrecord", "--bit-rate", "8000000", "--time-limit", str(duration), DEVICE_MP4],
        check=False,
        timeout=duration + 30,
    )
    if rec_res.returncode != 0:
        print(f"ERROR: screenrecord failed (rc={rec_res.returncode}): {rec_res.stderr}", file=sys.stderr)
        sys.exit(2)

    gfx_res = run_cmd(["adb", "shell", "dumpsys", "gfxinfo", PKG, "framestats"], check=False, timeout=15)
    gfx_stats = parse_gfxinfo_stats(gfx_res.stdout)

    os.makedirs(os.path.dirname(os.path.abspath(out_path)) or ".", exist_ok=True)
    pull_res = run_cmd(["adb", "pull", DEVICE_MP4, out_path], check=False, timeout=60)
    run_cmd(["adb", "shell", "rm", "-f", DEVICE_MP4], check=False)

    if pull_res.returncode != 0 or not os.path.exists(out_path):
        print(f"ERROR: Failed to pull {DEVICE_MP4} -> {out_path}: {pull_res.stderr}", file=sys.stderr)
        sys.exit(2)
    size = os.path.getsize(out_path)
    if size <= 0:
        print(f"ERROR: Pulled video {out_path} is 0 bytes.", file=sys.stderr)
        sys.exit(2)
    print(f"Pulled {out_path} ({size / (1024 * 1024):.2f} MB)")
    return gfx_stats


def probe_video(path: str) -> tuple[int, int, float, float]:
    res = run_cmd(
        [
            "ffprobe",
            "-v",
            "error",
            "-select_streams",
            "v:0",
            "-show_entries",
            "stream=width,height,r_frame_rate,avg_frame_rate,duration",
            "-of",
            "json",
            path,
        ],
        check=True,
    )
    data = json.loads(res.stdout)
    streams = data.get("streams", [])
    if not streams:
        print(f"ERROR: No video stream found in {path}", file=sys.stderr)
        sys.exit(2)
    st = streams[0]
    w = int(st["width"])
    h = int(st["height"])

    def parse_rate(val: str) -> float:
        if not val or val == "0/0":
            return 0.0
        if "/" in val:
            a, b = val.split("/", 1)
            return float(a) / max(1.0, float(b))
        return float(val)

    fps = parse_rate(st.get("avg_frame_rate", "")) or parse_rate(st.get("r_frame_rate", "")) or 60.0
    dur = float(st.get("duration") or 0.0)
    return w, h, fps, dur


def find_lyric_bands(row_bright_count: np.ndarray, y_lo: int, y_hi: int, min_band_h: int, merge_gap: int) -> list[tuple[int, int]]:
    """Find contiguous horizontal bands of bright/ink pixels in [y_lo, y_hi)."""
    sub = row_bright_count[y_lo:y_hi]
    if sub.size == 0:
        return []
    peak = float(np.max(sub))
    if peak < 3.0:
        return []
    thresh = max(3.0, peak * 0.08)
    mask = sub >= thresh
    bands: list[tuple[int, int]] = []
    start = None
    for idx, val in enumerate(mask):
        if val and start is None:
            start = idx
        elif not val and start is not None:
            if idx - start >= min_band_h:
                bands.append((y_lo + start, y_lo + idx))
            start = None
    if start is not None and len(mask) - start >= min_band_h:
        bands.append((y_lo + start, y_lo + len(mask)))

    if merge_gap <= 0:
        return bands
    # Merge wrapped lines belonging to the same paragraph if gap is small
    merged: list[tuple[int, int]] = []
    for b0, b1 in bands:
        if merged and (b0 - merged[-1][1]) <= merge_gap:
            merged[-1] = (merged[-1][0], b1)
        else:
            merged.append((b0, b1))
    return merged


def detect_baseline_drift_in_line(luma: np.ndarray, sat: np.ndarray, y0: int, y1: int, x0: int, x1: int) -> float | None:
    """
    On a SINGLE wrapped text line (not merged across rows), detect horizontally adjacent
    bright-white lit ink (Y > 210, low sat) and dim-gray unlit ink (90 < Y < 175, low sat)
    inside a word and return (gray_baseline - white_baseline) using the 95th percentile of y
    (stable baseline invariant to ascender/x-height differences).
    Positive values mean the white lit half sits HIGHER than the gray unlit half.
    """
    roi_y = luma[y0:y1, x0:x1]
    roi_s = sat[y0:y1, x0:x1]
    h, w = roi_y.shape
    if h < 10 or w < 24:
        return None
    # Estimate local background median from top/bottom border rows of the single-line ROI
    bg = float(np.median(np.concatenate([roi_y[:2, :].ravel(), roi_y[-2:, :].ravel()])))
    if bg > 150.0:
        return None

    low_sat = roi_s < 42.0
    white_mask = (roi_y > max(210.0, bg + 75.0)) & low_sat
    gray_mask = (roi_y > max(90.0, bg + 28.0)) & (roi_y < min(175.0, max(125.0, bg + 95.0))) & low_sat

    # Tight horizontal transition check within the same word
    w_cols = np.sum(white_mask, axis=0) >= 4
    g_cols = np.sum(gray_mask, axis=0) >= 4
    if not (np.any(w_cols) and np.any(g_cols)):
        return None

    w_idxs = np.where(w_cols)[0]
    g_idxs = np.where(g_cols)[0]
    transitions = []
    for wi in w_idxs:
        near_g = g_idxs[(g_idxs > wi) & (g_idxs - wi <= 14)]
        if near_g.size > 0:
            transitions.append((wi, near_g[0]))
    if not transitions:
        return None

    split_w, split_g = transitions[-1]
    wx0, wx1 = max(0, split_w - 32), min(w, split_w + 1)
    gx0, gx1 = max(0, split_g), min(w, split_g + 32)

    w_pts = np.where(white_mask[:, wx0:wx1])
    g_pts = np.where(gray_mask[:, gx0:gx1])
    if w_pts[0].size < 25 or g_pts[0].size < 25:
        return None

    # Use 90th-95th percentile y-position (font baseline) so ascenders like 'l'/'t'/'d'
    # next to lowercase 'o'/'u'/'c' don't cause false vertical centroid offsets.
    w_base = float(np.percentile(w_pts[0], 92))
    g_base = float(np.percentile(g_pts[0], 92))
    return g_base - w_base


def probe_packet_pts(path: str) -> list[float]:
    res = run_cmd(
        [
            "ffprobe",
            "-v",
            "error",
            "-select_streams",
            "v:0",
            "-show_entries",
            "packet=pts_time",
            "-of",
            "json",
            path,
        ],
        check=True,
    )
    data = json.loads(res.stdout)
    pts = [float(p["pts_time"]) for p in data.get("packets", []) if "pts_time" in p]
    return sorted(pts)


def detect_interlude_dot_band(
    luma: np.ndarray,
    sat: np.ndarray,
    any_ink: np.ndarray,
    y_lo: int,
    y_hi: int,
    x_lo: int,
    x_hi: int,
    bg_med: float,
) -> dict[str, Any] | None:
    """
    Dynamically detect a standalone 3-dot interlude row (intro or mid-song) in the left portion
    of the frame without any hardcoded y-offsets or phone-specific pixel dimensions.
    """
    h, w = luma.shape
    x_left_end = min(x_hi, int(w * 0.42))
    if x_left_end <= x_lo:
        return None
    row_sum_left = np.sum(any_ink[:, x_lo:x_left_end], axis=1)
    min_h = max(5, int(h * 0.004))
    max_h = max(18, int(h * 0.036))

    sub = row_sum_left[y_lo:y_hi]
    mask = sub >= 3
    cand_bands: list[tuple[int, int]] = []
    start = None
    for idx, val in enumerate(mask):
        if val and start is None:
            start = idx
        elif not val and start is not None:
            bh = idx - start
            if min_h <= bh <= max_h:
                cand_bands.append((y_lo + start, y_lo + idx))
            start = None
    if start is not None:
        bh = len(mask) - start
        if min_h <= bh <= max_h:
            cand_bands.append((y_lo + start, y_lo + len(mask)))

    min_dot_w = max(5, int(w * 0.009))
    max_dot_w = max(24, int(w * 0.060))
    for by0, by1 in cand_bands:
        bh = by1 - by0
        col_ink = np.sum(any_ink[by0:by1, x_lo:x_left_end], axis=0) >= max(2, int(bh * 0.25))
        blobs: list[tuple[int, int]] = []
        bs = None
        for cx, val in enumerate(col_ink):
            if val and bs is None:
                bs = cx
            elif not val and bs is not None:
                blobs.append((x_lo + bs, x_lo + cx))
                bs = None
        if bs is not None:
            blobs.append((x_lo + bs, x_lo + len(col_ink)))
        if len(blobs) != 3:
            continue
        widths = [b1 - b0 for b0, b1 in blobs]
        if any(dw < min_dot_w or dw > max_dot_w for dw in widths):
            continue
        if max(widths) / max(1, min(widths)) > 2.2:
            continue
        # Compact circular aspect ratio check
        if any((bh / max(1, dw)) < 0.45 or (bh / max(1, dw)) > 2.0 for dw in widths):
            continue
        g1 = blobs[1][0] - blobs[0][1]
        g2 = blobs[2][0] - blobs[1][1]
        if g1 < 2 or g2 < 2 or (max(g1, g2) / max(1, min(g1, g2))) > 1.8:
            continue
        # Ensure no lyric text sits on the right side of the same horizontal row band
        right_start = min(x_hi, blobs[2][1] + max(8, int(w * 0.02)))
        if right_start < x_hi and int(np.sum(any_ink[by0:by1, right_start:x_hi])) > bh * 3:
            continue
        roi_luma = luma[by0:by1, blobs[0][0] : blobs[2][1]]
        roi_mask = any_ink[by0:by1, blobs[0][0] : blobs[2][1]]
        roi_sat = sat[by0:by1, blobs[0][0] : blobs[2][1]]
        if int(np.sum(roi_mask)) < 15:
            continue
        if float(np.median(roi_sat[roi_mask])) > 48.0:
            continue
        ink_vals = roi_luma[roi_mask]
        mean_l = float(np.mean(ink_vals))
        peak_l = float(np.percentile(ink_vals, 95))
        return {
            "y0": by0,
            "y1": by1,
            "h": bh,
            "x0": blobs[0][0],
            "x1": blobs[2][1],
            "span_w": blobs[2][1] - blobs[0][0],
            "mean_luma": mean_l,
            "peak_luma": peak_l,
            "bg_med": bg_med,
        }
    return None


def analyze_video(path: str, check_interlude: bool = False) -> dict[str, Any]:
    w, h, fps, dur = probe_video(path)
    pts_list = probe_packet_pts(path)
    print(f"Probed {w}x{h} @ {fps:.2f} fps, duration={dur:.2f}s, real_packets={len(pts_list)}")

    # Decode native-resolution VFR frames directly (-fps_mode passthrough) so ffmpeg does NOT
    # insert synthetic duplicate frames when screenrecord emits variable frame intervals.
    cmd = [
        "ffmpeg",
        "-v",
        "error",
        "-i",
        path,
        "-fps_mode",
        "passthrough",
        "-f",
        "rawvideo",
        "-pix_fmt",
        "rgb24",
        "-",
    ]
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    assert proc.stdout is not None
    frame_bytes = w * h * 3

    # Dynamic vertical search zone (excludes header cover art / status bar and bottom gesture bar)
    y_search_lo = int(h * 0.16)
    y_search_hi = int(h * 0.78)
    x_margin = int(w * 0.05)
    x_lo = x_margin
    x_hi = w - x_margin
    x_left_end = int(w * 0.45)

    frame_idx = 0
    max_frame_luma = 0.0
    row_centroids_hist: list[list[float]] = []
    white_counts_hist: list[list[int]] = []
    single_lines_hist: list[list[tuple[int, int]]] = []
    dot_band_hist: list[dict[str, Any] | None] = []
    line_p95_luma_hist: list[list[float]] = []
    line_white_left_hist: list[list[int]] = []
    active_line_sig_hist: list[bytes] = []
    active_line_white_hist: list[int] = []
    active_line_inword_hist: list[bool] = []
    baseline_drifts: list[float] = []
    est_row_spacing: list[float] = []
    # Track centroid displacement ONLY on bands fully inside [y_search_lo + pad, y_search_hi - pad]
    inner_lo = y_search_lo + int(h * 0.015)
    inner_hi = y_search_hi - int(h * 0.015)
    prev_inner_lines: list[tuple[int, int, float]] = []
    dy_series: list[float] = []
    prev_band_y0: int | None = None
    prev_band_y1: int | None = None

    while True:
        buf = proc.stdout.read(frame_bytes)
        if len(buf) < frame_bytes:
            break
        rgb = np.frombuffer(buf, dtype=np.uint8).reshape((h, w, 3))
        r = rgb[:, :, 0].astype(np.float32)
        g = rgb[:, :, 1].astype(np.float32)
        b = rgb[:, :, 2].astype(np.float32)
        luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
        cmax = np.maximum(np.maximum(r, g), b)
        cmin = np.minimum(np.minimum(r, g), b)
        sat = cmax - cmin

        frame_mean = float(np.mean(luma))
        if frame_mean > max_frame_luma:
            max_frame_luma = frame_mean

        # Estimate background luminance from vertical margins inside the lyrics region
        bg_med = float(np.median(luma[y_search_lo:y_search_hi, : max(8, x_margin)]))
        white_ink = (luma > max(205.0, bg_med + 70.0)) & (sat < 42.0)
        any_ink = (luma > max(100.0, bg_med + 30.0)) & (sat < 52.0)

        row_ink = np.sum(any_ink[:, x_lo:x_hi], axis=1)
        min_band_h = max(6, int(h * 0.008))
        merge_gap = max(4, int(h * 0.012))
        bands = find_lyric_bands(row_ink, y_search_lo, y_search_hi, min_band_h=min_band_h, merge_gap=merge_gap)
        single_lines = find_lyric_bands(row_ink, y_search_lo, y_search_hi, min_band_h=min_band_h, merge_gap=0)

        row_centroids: list[float] = []
        row_whites: list[int] = []
        for by0, by1 in bands[:4]:
            weights = row_ink[by0:by1].astype(np.float32)
            ys = np.arange(by0, by1, dtype=np.float32)
            denom = float(np.sum(weights))
            cy = float(np.sum(ys * weights) / denom) if denom > 0 else float(0.5 * (by0 + by1))
            row_centroids.append(cy)
            left_w = int(np.sum(white_ink[by0:by1, x_lo:x_left_end]))
            row_whites.append(left_w)

        row_centroids_hist.append(row_centroids)
        white_counts_hist.append(row_whites)
        single_lines_hist.append(single_lines)
        if check_interlude:
            dot_info = detect_interlude_dot_band(luma, sat, any_ink, int(h * 0.14), y_search_hi, x_lo, x_hi, bg_med)
            dot_band_hist.append(dot_info)
            lp95: list[float] = []
            lwl: list[int] = []
            for by0, by1 in bands[:4]:
                rm = any_ink[by0:by1, x_lo:x_hi]
                if int(np.sum(rm)) >= 12:
                    lp95.append(float(np.percentile(luma[by0:by1, x_lo:x_hi][rm], 95)))
                else:
                    lp95.append(bg_med)
                lwl.append(int(np.sum(white_ink[by0:by1, x_lo:x_left_end])))
            line_p95_luma_hist.append(lp95)
            line_white_left_hist.append(lwl)
        else:
            dot_band_hist.append(None)
            line_p95_luma_hist.append([])
            line_white_left_hist.append([])

        if len(row_centroids) >= 2:
            spacing = row_centroids[1] - row_centroids[0]
            if spacing > h * 0.03:
                est_row_spacing.append(spacing)

        # Track smooth upward motion across unclipped inner single text lines (never distorted by top header clipping)
        cur_inner: list[tuple[int, int, float]] = []
        for ly0, ly1 in single_lines:
            if ly0 >= inner_lo and ly1 <= inner_hi:
                weights = row_ink[ly0:ly1].astype(np.float32)
                ys = np.arange(ly0, ly1, dtype=np.float32)
                denom = float(np.sum(weights))
                cy = float(np.sum(ys * weights) / denom) if denom > 0 else 0.5 * (ly0 + ly1)
                cur_inner.append((ly0, ly1, cy))

        if prev_inner_lines and cur_inner:
            # Match each inner line 1-to-1 to its nearest predecessor within 0.65 * typical spacing
            dys = []
            for _, _, cy in cur_inner:
                best = min((cy - pcy for _, _, pcy in prev_inner_lines), key=lambda d: abs(d))
                if abs(best) < h * 0.055:
                    dys.append(best)
            # Only treat as vertical motion if at least half of matched lines moved coherently
            # (prevents a single bottom-most faint line popping over threshold from looking like a jump).
            if dys and (len(dys) < 2 or abs(float(np.median(dys))) <= 1.0 or float(np.std(dys)) < abs(float(np.median(dys))) * 0.9):
                dy_series.append(float(np.median(dys)))
            else:
                dy_series.append(0.0)
        else:
            dy_series.append(0.0)
        prev_inner_lines = cur_inner

        # Active single-line sweep cadence signature & baseline-lift measurement
        if single_lines:
            for ly0, ly1 in single_lines[:3]:
                drift = detect_baseline_drift_in_line(luma, sat, ly0, ly1, x_lo, x_hi)
                if drift is not None and abs(drift) < 10.0:
                    baseline_drifts.append(drift)
            # Hash the full active paragraph ROI (bands[0]) and track white count over that EXACT same ROI
            # so a finished wrapped line 0 above a sweeping wrapped line 1 never reports a false 67-frame freeze.
            ab0, ab1 = bands[0]
            if prev_band_y0 == ab0 and prev_band_y1 == ab1:
                active_line_sig_hist.append(white_ink[ab0:ab1, x_lo:x_hi].astype(np.uint8).tobytes())
            else:
                active_line_sig_hist.append(b"__SHIFT__")
                prev_band_y0, prev_band_y1 = ab0, ab1
            active_line_white_hist.append(int(np.sum(white_ink[ab0:ab1, x_lo:x_hi])))
            # Detect whether a sweep edge sits INSIDE a glyph (white & gray within <= 4 px on same single line)
            # vs waiting cleanly in a whitespace gap between two words (e.g. "my   life").
            in_word = False
            for ly0, ly1 in single_lines[:3]:
                if ly0 < ab0 or ly1 > ab1:
                    continue
                ly_luma = luma[ly0:ly1, x_lo:x_hi]
                ly_sat = sat[ly0:ly1, x_lo:x_hi]
                wm = (ly_luma > max(205.0, bg_med + 70.0)) & (ly_sat < 42.0)
                gm = (ly_luma > max(90.0, bg_med + 28.0)) & (ly_luma < min(175.0, max(125.0, bg_med + 95.0))) & (ly_sat < 42.0)
                w_cols = np.where(np.sum(wm, axis=0) >= 3)[0]
                g_cols = np.where(np.sum(gm, axis=0) >= 3)[0]
                if w_cols.size > 0 and g_cols.size > 0:
                    for wi in w_cols:
                        if np.any((g_cols > wi) & (g_cols - wi <= 4)):
                            in_word = True
                            break
                if in_word:
                    break
            active_line_inword_hist.append(in_word)
        else:
            active_line_sig_hist.append(b"")
            active_line_white_hist.append(0)
            active_line_inword_hist.append(False)

        frame_idx += 1

    proc.stdout.close()
    stderr_out = proc.stderr.read().decode("utf-8", errors="replace")
    proc.wait()
    if proc.returncode != 0:
        print(f"ERROR: ffmpeg decode failed: {stderr_out}", file=sys.stderr)
        sys.exit(2)

    if frame_idx < 10:
        print(f"ERROR: Too few frames decoded ({frame_idx}).", file=sys.stderr)
        sys.exit(2)
    if max_frame_luma < 3.0:
        print(f"ERROR: Video appears uniform black (max mean luma={max_frame_luma:.2f}) — possible FLAG_SECURE.", file=sys.stderr)
        sys.exit(2)

    frame_ms = 1000.0 / max(1.0, fps)
    row_spacing = float(np.median(est_row_spacing)) if est_row_spacing else h * 0.08
    scroll_thresh_px = max(2.0, h * 0.004)  # >= 0.4% of frame height

    # --- Check 1: Pre-trace check ---
    # Find upward scroll starts (when row #1 or #2 centroid shifts up by >= 0.4% of frame height)
    transitions: list[dict[str, Any]] = []
    pretrace_failures = 0
    i = 2
    while i < frame_idx - 2:
        if len(row_centroids_hist[i]) >= 2 and len(row_centroids_hist[i - 1]) >= 2:
            shift0 = row_centroids_hist[i - 1][0] - row_centroids_hist[i][0]
            shift1 = row_centroids_hist[i - 1][1] - row_centroids_hist[i][1]
            # Scroll upward starts when centroid moves UP (positive shift >= 0.4% H)
            if max(shift0, shift1) >= scroll_thresh_px:
                t_scroll = i
                # Backtrack to find start of contiguous upward scroll motion
                while t_scroll > 1 and len(row_centroids_hist[t_scroll - 1]) >= 2 and len(row_centroids_hist[t_scroll]) >= 2:
                    s0 = row_centroids_hist[t_scroll - 1][0] - row_centroids_hist[t_scroll][0]
                    s1 = row_centroids_hist[t_scroll - 1][1] - row_centroids_hist[t_scroll][1]
                    if max(s0, s1) >= scroll_thresh_px * 0.45:
                        t_scroll -= 1
                    else:
                        break
                # Look back up to 1.0s before scroll start for early white growth on left side of row #2
                lookback = max(0, t_scroll - int(fps * 1.0))
                base_window = [white_counts_hist[k][1] for k in range(lookback, max(lookback + 1, t_scroll - 1)) if len(white_counts_hist[k]) >= 2]
                baseline_w = float(np.median(base_window)) if base_window else 0.0
                row2_grow_thresh = max(35.0, baseline_w * 1.35 + 25.0)
                t_white = None
                for k in range(lookback, t_scroll + 1):
                    # Skip frames where row #2 holds an interlude dot band (not early lyric pre-trace)
                    if check_interlude and dot_band_hist[k] is not None:
                        continue
                    if len(white_counts_hist[k]) >= 2 and white_counts_hist[k][1] >= row2_grow_thresh:
                        # Require growth sustained for at least 2 frames (or reaching scroll frame)
                        sustained = k == t_scroll or (
                            k + 1 < frame_idx
                            and len(white_counts_hist[k + 1]) >= 2
                            and white_counts_hist[k + 1][1] >= row2_grow_thresh * 0.9
                        )
                        if sustained:
                            t_white = k
                            break
                lead_frames = (t_scroll - t_white) if t_white is not None else 0
                is_fail = lead_frames > 1
                if is_fail:
                    pretrace_failures += 1
                transitions.append(
                    {
                        "t_scroll_frame": t_scroll,
                        "t_scroll_s": t_scroll / fps,
                        "t_white_row2_frame": t_white,
                        "lead_frames": lead_frames,
                        "lead_ms": lead_frames * frame_ms,
                        "baseline_w": baseline_w,
                        "fail": is_fail,
                    }
                )
                # Skip past this scroll transition
                i = t_scroll + max(8, int(fps * 0.6))
                continue
        i += 1

    # --- Check 2: Scroll-snap check ---
    snap_thresh_px = 0.20 * row_spacing
    snap_events: list[tuple[int, float]] = []
    for k in range(1, len(dy_series) - 1):
        # Flag upward/downward single-frame jump > 20% row spacing when both immediate neighbors are calm (< 25% of jump)
        cur = abs(dy_series[k])
        prev_d = abs(dy_series[k - 1])
        next_d = abs(dy_series[k + 1])
        if cur > snap_thresh_px and prev_d < cur * 0.25 and next_d < cur * 0.25:
            # Ignore huge whole-line exit replacements (> 75% row spacing when line 0 disappeared off top)
            if cur <= row_spacing * 0.78:
                snap_events.append((k, cur))

    # --- Check 3: Baseline-lift check ---
    median_drift = float(np.median(baseline_drifts)) if baseline_drifts else 0.0
    p75_drift = float(np.percentile(baseline_drifts, 75)) if baseline_drifts else 0.0
    baseline_fail = len(baseline_drifts) >= 5 and median_drift > 1.5

    # --- Check 4: Sweep cadence check ---
    freeze_limit = 3 if fps >= 45.0 else 2
    max_freeze_run = 0
    freeze_events = 0
    cur_run = 0
    for k in range(1, len(active_line_sig_hist)):
        sig = active_line_sig_hist[k]
        prev_sig = active_line_sig_hist[k - 1]
        if not sig or sig == b"__SHIFT__" or prev_sig == b"__SHIFT__":
            cur_run = 0
            continue
        # Only count freezes while line is actively sweeping forward (white ink growing before and after, not fading out or resting at a pause)
        pre_lo = max(0, k - 6)
        post_hi = min(len(active_line_white_hist), k + 7)
        pre_w = active_line_white_hist[pre_lo:k]
        post_w = active_line_white_hist[k + 1 : post_hi]
        is_sweeping = (
            active_line_inword_hist[k]
            and bool(pre_w)
            and bool(post_w)
            and (active_line_white_hist[k] - min(pre_w)) > 20
            and (max(post_w) - active_line_white_hist[k]) > 20
        )
        if is_sweeping and sig == prev_sig:
            cur_run += 1
            if cur_run > max_freeze_run:
                max_freeze_run = cur_run
            if cur_run == freeze_limit:
                freeze_events += 1
        else:
            cur_run = 0

    interlude_report: dict[str, Any] | None = None
    if check_interlude:
        # Group contiguous detections (allowing up to 2-frame gaps) into interlude windows
        windows: list[tuple[int, int]] = []
        ws = None
        last_hit = -99
        for k, d in enumerate(dot_band_hist):
            if d is not None:
                if ws is None:
                    ws = k
                last_hit = k
            elif ws is not None and (k - last_hit) > 10:
                if last_hit - ws >= 5:
                    windows.append((ws, last_hit))
                ws = None
        if ws is not None and (last_hit - ws) >= 5:
            windows.append((ws, last_hit))

        slot_ok = len(windows) > 0
        focus_ok = len(windows) > 0
        fade_ok = len(windows) > 0
        collapse_ok = len(windows) > 0
        win_details: list[str] = []

        for w_idx, (f0, f1) in enumerate(windows):
            hits = [k for k in range(f0, f1 + 1) if dot_band_hist[k] is not None]
            xs = [dot_band_hist[k]["x0"] for k in hits if dot_band_hist[k] is not None]
            max_x_ratio = max(xs) / max(1.0, float(w))
            x_drift_ratio = (max(xs) - min(xs)) / max(1.0, float(w))
            left_locked = (max_x_ratio <= 0.16) and (x_drift_ratio <= 0.06)

            # Check mid-song separation and focus handoff during middle 60% of window
            mid_lo = f0 + int((f1 - f0) * 0.20)
            mid_hi = max(mid_lo + 1, f0 + int((f1 - f0) * 0.80))
            above_gaps: list[int] = []
            prev_p95s: list[float] = []
            next_whites: list[int] = []
            is_mid = False
            for k in range(mid_lo, mid_hi):
                d = dot_band_hist[k]
                if d is None:
                    continue
                above = [sl for sl in single_lines_hist[k] if sl[1] <= d["y0"]]
                below = [sl for sl in single_lines_hist[k] if sl[0] >= d["y1"]]
                if above:
                    is_mid = True
                    above_gaps.append(d["y0"] - above[-1][1])
                    # Find max p95 luma of previous line block directly above dot band
                    py0, py1 = above[-1]
                    if line_p95_luma_hist[k]:
                        # Closest band above dots
                        prev_p95s.append(line_p95_luma_hist[k][0])
                if below:
                    # Measure white ink strictly on the FIRST upcoming lyric line BELOW the dot band
                    # (never on the dot band itself!).
                    below_idx = next((bi for bi, cy in enumerate(row_centroids_hist[k]) if cy >= d["y1"]), -1)
                    if below_idx >= 0 and below_idx < len(white_counts_hist[k]):
                        next_whites.append(white_counts_hist[k][below_idx])

            min_sep = max(8, int(h * 0.010))
            sep_ok = (not is_mid) or (float(np.median(above_gaps)) >= min_sep)
            this_slot_ok = left_locked and sep_ok
            slot_ok = slot_ok and this_slot_ok

            prev_dim_ok = (not is_mid) or (not prev_p95s) or (float(np.median(prev_p95s)) < 185.0)
            next_queued_ok = (not next_whites) or (float(np.median(next_whites)) < 250.0)
            this_focus_ok = prev_dim_ok and next_queued_ok
            focus_ok = focus_ok and this_focus_ok

            # Smooth fade & shrink exit across tail of window (check only if window ends before last 4 frames)
            ends_in_clip = f1 < (frame_idx - 5)
            max_drop_frac = 0.0
            exit_frames = 0
            if ends_in_clip:
                tail_hits = [k for k in range(max(f0, f1 - int(fps * 1.0)), f1 + 1) if dot_band_hist[k] is not None]
                lumas = [dot_band_hist[k]["mean_luma"] for k in tail_hits if dot_band_hist[k] is not None]
                bhs = [dot_band_hist[k]["h"] for k in tail_hits if dot_band_hist[k] is not None]
                for idx in range(1, len(lumas)):
                    if lumas[idx - 1] > 80.0:
                        drop = (lumas[idx - 1] - lumas[idx]) / lumas[idx - 1]
                        if drop > max_drop_frac:
                            max_drop_frac = drop
                peak_bh = max(bhs) if bhs else 1
                peak_luma = max(lumas) if lumas else 1.0
                exit_frames = sum(
                    1
                    for lh, bh in zip(lumas[-min(len(lumas), int(fps * 0.8)) :], bhs[-min(len(bhs), int(fps * 0.8)) :])
                    if lh < peak_luma * 0.90 or bh < peak_bh * 0.90
                )
                this_fade_ok = max_drop_frac <= 0.50 and exit_frames >= 2
                fade_ok = fade_ok and this_fade_ok
            else:
                this_fade_ok = True

            # Height-collapse & simultaneous glide check across [f1 - 5 .. f1 + 35]
            max_gap_snap = 0.0
            if ends_in_clip:
                gap_series: list[float] = []
                for k in range(max(0, f1 - 5), min(frame_idx, f1 + 35)):
                    d = dot_band_hist[k]
                    ref_top = d["y0"] if d is not None else y_search_lo
                    if is_mid:
                        above = [sl for sl in single_lines_hist[k] if sl[1] < (d["y0"] if d else y_search_lo + int(h * 0.12))]
                        if above:
                            ref_top = above[-1][1]
                    below = [sl for sl in single_lines_hist[k] if sl[0] > ref_top + 4]
                    if below:
                        gap_series.append(float(below[0][0] - ref_top))
                for idx in range(1, len(gap_series) - 1):
                    delta = abs(gap_series[idx] - gap_series[idx - 1])
                    if delta > max_gap_snap and abs(gap_series[idx - 1] - gap_series[max(0, idx - 2)]) < delta * 0.3:
                        max_gap_snap = delta
                this_collapse_ok = max_gap_snap <= row_spacing * 0.25
                collapse_ok = collapse_ok and this_collapse_ok
            else:
                this_collapse_ok = True

            win_details.append(
                f"win#{w_idx + 1} {'MID' if is_mid else 'INTRO'} f{f0}..f{f1} ({(f1 - f0) / fps:.2f}s) "
                f"x0_max={max_x_ratio:.3f} sep={int(np.median(above_gaps)) if above_gaps else -1}px "
                f"prev_p95={np.median(prev_p95s) if prev_p95s else 0:.0f} "
                f"drop={max_drop_frac * 100:.0f}% exit_f={exit_frames} snap={max_gap_snap:.1f}px "
                f"[{'OK' if (this_slot_ok and this_focus_ok and this_fade_ok and this_collapse_ok) else 'FAIL'}]"
            )

        interlude_report = {
            "window_count": len(windows),
            "slot_pass": slot_ok,
            "focus_pass": focus_ok,
            "fade_pass": fade_ok,
            "collapse_pass": collapse_ok,
            "details": win_details,
        }

    return {
        "width": w,
        "height": h,
        "fps": fps,
        "duration_s": dur,
        "frames": frame_idx,
        "row_spacing_px": row_spacing,
        "transitions": transitions,
        "pretrace_failures": pretrace_failures,
        "pretrace_pass": pretrace_failures == 0,
        "snap_events": snap_events,
        "snap_thresh_px": snap_thresh_px,
        "snap_pass": len(snap_events) == 0,
        "baseline_samples": len(baseline_drifts),
        "baseline_median_px": median_drift,
        "baseline_p75_px": p75_drift,
        "baseline_pass": not baseline_fail,
        "max_freeze_run": max_freeze_run,
        "freeze_events": freeze_events,
        "freeze_limit": freeze_limit,
        "cadence_pass": max_freeze_run < freeze_limit,
        "interlude": interlude_report,
    }


def print_report(result: dict[str, Any], gfx: dict[str, Any]) -> bool:
    print()
    print("=== MochyAndroid Lyrics Recording Verification ===")
    print(
        f"Video: {result['width']}x{result['height']} @ {result['fps']:.2f} fps | "
        f"{result['frames']} frames | row_spacing={result['row_spacing_px']:.1f}px"
    )
    print(
        f"GfxInfo: frames={gfx['total_frames']} janky={gfx['janky_frames']} ({gfx['jank_pct']:.2f}%) | "
        f"p50={gfx['p50_ms']}ms p90={gfx['p90_ms']}ms p95={gfx['p95_ms']}ms p99={gfx['p99_ms']}ms"
    )
    print()

    rows = [
        (
            "Pre-trace (row #2)",
            "PASS" if result["pretrace_pass"] else "FAIL",
            f"transitions={len(result['transitions'])}, early_fails={result['pretrace_failures']}",
        ),
        (
            "Scroll-snap",
            "PASS" if result["snap_pass"] else "FAIL",
            f"snaps={len(result['snap_events'])}, thresh={result['snap_thresh_px']:.1f}px",
        ),
        (
            "Baseline-lift",
            "PASS" if result["baseline_pass"] else "FAIL",
            f"samples={result['baseline_samples']}, median={result['baseline_median_px']:+.2f}px, p75={result['baseline_p75_px']:+.2f}px (limit <= +1.50px)",
        ),
        (
            "Sweep cadence",
            "PASS" if result["cadence_pass"] else "FAIL",
            f"max_freeze={result['max_freeze_run']}f, events={result['freeze_events']} (limit < {result['freeze_limit']}f)",
        ),
    ]
    interlude = result.get("interlude")
    if interlude is not None:
        rows.extend(
            [
                (
                    "Interlude main slot",
                    "PASS" if interlude["slot_pass"] else "FAIL",
                    f"windows={interlude['window_count']}",
                ),
                (
                    "Interlude focus",
                    "PASS" if interlude["focus_pass"] else "FAIL",
                    "prev=PAST dimmed, next=QUEUED unlit",
                ),
                (
                    "Interlude fade/shrink",
                    "PASS" if interlude["fade_pass"] else "FAIL",
                    "single-frame luma drop <= 50%, multi-frame exit",
                ),
                (
                    "Interlude collapse",
                    "PASS" if interlude["collapse_pass"] else "FAIL",
                    "gap snap <= 25% row_spacing, no phantom gap",
                ),
            ]
        )

    print(f"{'Check':<22} {'Result':<8} Details")
    print("-" * 74)
    for name, status, detail in rows:
        print(f"{name:<22} {status:<8} {detail}")

    if interlude is not None:
        print("\nInterlude Windows:")
        if not interlude["details"]:
            print("  NONE DETECTED (FAIL: capture did not cross an interlude window)")
        for line in interlude["details"]:
            print(f"  {line}")

    if result["transitions"]:
        print("\nDetected Transitions:")
        for tr in result["transitions"]:
            tw = "none" if tr["t_white_row2_frame"] is None else f"f{tr['t_white_row2_frame']}"
            flag = "FAIL" if tr["fail"] else "OK"
            print(
                f"  t={tr['t_scroll_s']:5.2f}s  scroll=f{tr['t_scroll_frame']}  "
                f"row2_white={tw}  lead={tr['lead_frames']}f ({tr['lead_ms']:.0f}ms)  [{flag}]"
            )
    if result["snap_events"]:
        print("\nScroll Snaps:")
        for fk, dy in result["snap_events"][:10]:
            print(f"  f{fk}: dy={dy:.1f}px")

    overall = (
        result["pretrace_pass"]
        and result["snap_pass"]
        and result["baseline_pass"]
        and result["cadence_pass"]
    )
    if interlude is not None:
        overall = (
            overall
            and interlude["window_count"] > 0
            and interlude["slot_pass"]
            and interlude["focus_pass"]
            and interlude["fade_pass"]
            and interlude["collapse_pass"]
        )
    print()
    print(f"OVERALL: {'PASS' if overall else 'FAIL'}")
    return overall


def main() -> int:
    parser = argparse.ArgumentParser(description="Record & verify MochyAndroid synced lyrics on device.")
    parser.add_argument("--duration", type=int, default=15, help="Recording duration in seconds (default: 15)")
    parser.add_argument("--out", default="/tmp/mochy_lyrics_verify.mp4", help="Local MP4 output path")
    parser.add_argument("--analyze-only", default="", help="Skip adb recording and analyze an existing MP4")
    parser.add_argument("--check-interlude", action="store_true", help="Run standalone interlude-dot checks (intro/mid-song)")
    args = parser.parse_args()

    if args.analyze_only:
        if not os.path.exists(args.analyze_only):
            print(f"ERROR: File not found: {args.analyze_only}", file=sys.stderr)
            return 2
        gfx = {"total_frames": 0, "janky_frames": 0, "jank_pct": 0.0, "p50_ms": None, "p90_ms": None, "p95_ms": None, "p99_ms": None}
        result = analyze_video(args.analyze_only, check_interlude=args.check_interlude)
    else:
        ensure_authorized_device()
        gfx = record_screen(duration=max(3, args.duration), out_path=args.out)
        result = analyze_video(args.out, check_interlude=args.check_interlude)

    return 0 if print_report(result, gfx) else 1


if __name__ == "__main__":
    raise SystemExit(main())
