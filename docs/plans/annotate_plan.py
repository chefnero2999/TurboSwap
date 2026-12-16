"""Annotated plan v2 — corrected: ONE preview per tab, no preview section anywhere.

Screenshot untouched; numbered callouts on the element, legend appended below.
Y coords measured from the screenshots (colour-edge scan), not estimated.
"""
from PIL import Image, ImageDraw, ImageFont

FB = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
FR = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"

GREEN = (46, 204, 113)
AMBER = (243, 156, 18)
BLUE = (56, 160, 232)
RED = (231, 76, 60)

LEGEND_BG = (16, 18, 24)
TXT = (236, 239, 244)
DIM = (168, 176, 190)

f_num = ImageFont.truetype(FB, 30)
f_row = ImageFont.truetype(FB, 26)
f_dsc = ImageFont.truetype(FR, 23)
f_hd = ImageFont.truetype(FB, 32)


def callout(d, cx, cy, n, color, r=26):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=color, outline=(10, 12, 16), width=4)
    tw = d.textlength(str(n), font=f_num)
    d.text((cx - tw / 2, cy - 20), str(n), font=f_num, fill=(10, 12, 16))


def annotate(src, out, title, marks, legend):
    img = Image.open(src).convert("RGB")
    W, H = img.size
    d = ImageDraw.Draw(img)
    for m in marks:
        if m.get("rect"):
            d.rectangle(m["rect"], outline=m["color"], width=5)
        callout(d, m["cx"], m["cy"], m["n"], m["color"])

    row_h, pad = 74, 34
    lh = 96 + row_h * len(legend) + 40
    canvas = Image.new("RGB", (W, H + lh), LEGEND_BG)
    canvas.paste(img, (0, 0))
    d2 = ImageDraw.Draw(canvas)

    y = H + 18
    d2.text((pad, y), title, font=f_hd, fill=TXT)
    y += 62
    x = pad
    for label, col in [("stays", GREEN), ("moves", AMBER), ("new", BLUE), ("deleted", RED)]:
        d2.ellipse([x, y, x + 20, y + 20], fill=col)
        d2.text((x + 28, y - 4), label, font=f_dsc, fill=DIM)
        x += d2.textlength(label, font=f_dsc) + 78
    y += 46

    for n, text, color in legend:
        d2.ellipse([pad, y + 10, pad + 40, y + 50], fill=color)
        tw = d2.textlength(str(n), font=f_row)
        d2.text((pad + 20 - tw / 2, y + 14), str(n), font=f_row, fill=(10, 12, 16))
        line, lines = "", []
        for w_ in text.split():
            trial = (line + " " + w_).strip()
            if d2.textlength(trial, font=f_dsc) > W - pad - 90:
                lines.append(line); line = w_
            else:
                line = trial
        lines.append(line)
        yy = y + 4
        for ln in lines[:2]:
            d2.text((pad + 58, yy), ln, font=f_dsc, fill=TXT)
            yy += 32
        y += row_h
    canvas.save(out, quality=93)
    print(out, canvas.size)


BAR = ["Engine", "Quality", "Faces", "Trim", "Status"]

# ------------------------------------------------------------------ VIDEO TAB
annotate(
    "uploads/Screenshot_2026-12-12-19-56-40-771_com.neroturbo.swap.jpg",
    "plan_video_tab.jpg",
    "VIDEO TAB — 5 sections, ONE preview",
    [
        {"n": 1, "cx": 540, "cy": 573, "color": GREEN, "rect": (34, 262, 1046, 884)},
        {"n": 2, "cx": 120, "cy": 988, "color": AMBER, "rect": (34, 896, 1046, 1080)},
        {"n": 3, "cx": 540, "cy": 1126, "color": BLUE},
        {"n": 4, "cx": 120, "cy": 1250, "color": BLUE, "rect": (34, 1092, 1046, 1350)},
        {"n": 5, "cx": 120, "cy": 1450, "color": GREEN, "rect": (34, 1360, 1046, 1730)},
        {"n": 6, "cx": 120, "cy": 1900, "color": GREEN, "rect": (34, 1782, 1046, 2260)},
    ],
    [
        (1, "THE ONLY PREVIEW. Untouched size (1012x622 = 16:10). Scrolls up and away — nothing is pinned.", GREEN),
        (2, "The 'Pick a clip' row MOVES to sit directly under the picture. One row, same wording.", AMBER),
        (3, "NEW sticky bar: Engine | Quality | Faces | Trim | Status. Tap only. It slides up with the picture, then sticks to the top.", BLUE),
        (4, "SECTION 'Engine' — the new home for CPU Only / XNNPACK / NNAPI plus the thread stepper. Replaces this header area.", BLUE),
        (5, "SECTION 'Quality' — Fast / Balanced / Quality profiles, then Blend, Mask Expand & Anti-Mosaic. Content unchanged.", GREEN),
        (6, "SECTION 'Status' — codec, Live Preview, Metrics, Face Rec %, export path, took, approx left. No trim here.", GREEN),
    ],
)

# --------------------------------------------------------------------- V2 TAB
annotate(
    "uploads/Screenshot_2026-12-12-19-56-46-747_com.neroturbo.swap.jpg",
    "plan_v2_tab.jpg",
    "V2 TAB — 5 sections, ONE preview",
    [
        {"n": 1, "cx": 700, "cy": 308, "color": GREEN, "rect": (280, 253, 800, 363)},
        {"n": 2, "cx": 900, "cy": 470, "color": GREEN, "rect": (34, 408, 1046, 1042)},
        {"n": 3, "cx": 120, "cy": 1250, "color": GREEN, "rect": (34, 1180, 1046, 1320)},
        {"n": 4, "cx": 120, "cy": 1375, "color": AMBER, "rect": (34, 1330, 1046, 1420)},
        {"n": 5, "cx": 540, "cy": 1670, "color": BLUE},
        {"n": 6, "cx": 120, "cy": 1560, "color": BLUE, "rect": (34, 1516, 1046, 1624)},
        {"n": 7, "cx": 120, "cy": 1730, "color": BLUE, "rect": (34, 1660, 1046, 1740)},
        {"n": 8, "cx": 120, "cy": 1900, "color": BLUE, "rect": (34, 1760, 1046, 2070)},
        {"n": 9, "cx": 540, "cy": 2200, "color": RED, "rect": (34, 2100, 1046, 2330)},
    ],
    [
        (1, "Video / Photo switch — STAYS, above the bar. Render replaces it in the bar, so no duplicate.", GREEN),
        (2, "THE ONLY PREVIEW. Untouched (1012x634 = 16:10). No zoom, no pan, no second copy anywhere.", GREEN),
        (3, "Source | Target video — STAYS, part of SECTION 'Render'.", GREEN),
        (4, "Privacy sentence — MOVES to the foot of 'Render' so it stops interrupting.", AMBER),
        (5, "NEW sticky bar: Render | Faces | Quality | Trim | Status. Tap only.", BLUE),
        (6, "Identity sources + Manage source photos become SECTION 'Faces'.", BLUE),
        (7, "Trim becomes SECTION 'Trim'.", BLUE),
        (8, "Face mask crop + eye guard + detection strength become SECTION 'Quality'.", BLUE),
        (9, "DELETED: zoom/pan controller, 'pinch to zoom' hint, my 300 px cap. Eye guard switch stays.", RED),
    ],
)
