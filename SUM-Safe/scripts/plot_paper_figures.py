"""Draw Figs. 16-27 of Sra & Chand (2024) from the CSV files written by `run.cmd paper`.

Usage:  python scripts/plot_paper_figures.py [resultFolder]   (default results/local/paper)
Needs Python 3 and matplotlib. Figures are written to <resultFolder>/figures/figNN.png.

Layout follows the paper: one 2x2 grid per figure, panels (a)-(d) = Accidents (first 36.4K
transactions), Chess, Connect, Mushroom; dashed grid, bold axis labels, the paper's marker
shapes and colours, and a shared legend. SUM-Safe (and m-SUM where the paper has none) are
added as extra lines. A point whose run hit the deadline is not drawn, as in the paper; the
panel lists such algorithms in a small note instead.
"""
from pathlib import Path
import csv
import sys

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.ticker import FuncFormatter

ROOT = Path(__file__).resolve().parents[1]
FOLDER = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "results/local/paper"
if not FOLDER.is_absolute():
    FOLDER = ROOT / FOLDER
OUT = FOLDER / "figures"
OUT.mkdir(parents=True, exist_ok=True)

PANELS = [("accidents", "(a) Accidents (36.4K)"), ("chess", "(b) Chess"),
          ("connect", "(c) Connect"), ("mushroom", "(d) Mushroom")]

# label, colour, marker, linestyle -- paper colours/markers, project additions in orange/purple
STYLE = {
    "ulb-miner": ("ULB", "blue", "<", "-"),
    "sum-original": ("SUM", "green", "v", "-"),
    "m-sum": ("m-SUM", "black", "p", "-"),
    "sum-safe": ("SUM-Safe (ours)", "darkorange", "s", "--"),
    "fhm-freq": ("FHM_Freq", "blue", ">", "-"),
    "eihi": ("EIHI", "blue", "o", "-"),
    "fhmds": ("FHMDS", "blue", "o", "-"),
    "fhmds-naive": ("N-FHMDS", "red", "o", "-"),
}
# In Figs. 19-27 the paper draws SUM in black.
SUM_BLACK = ("SUM", "black", ">", "-")


def read(name):
    """Return the rows of one CSV file, or [] if that part was not run."""
    path = FOLDER / name
    if not path.exists():
        return []
    with path.open(newline="", encoding="utf-8") as stream:
        return list(csv.DictReader(stream))


def number(value):
    """Convert a CSV cell to float, or None if empty."""
    return float(value) if value not in (None, "") else None


def kilo(x, _pos=None):
    """Tick formatter: 500000 -> 500K, 16000000 -> 16M."""
    if abs(x) >= 1e6:
        return f"{x / 1e6:g}M"
    if abs(x) >= 1e3:
        return f"{x / 1e3:g}K"
    return f"{x:g}"


def grid_axes(title):
    """Create a 2x2 figure in the paper's style and return (figure, axes by dataset)."""
    fig, axes = plt.subplots(2, 2, figsize=(10, 8.6))
    fig.suptitle(title, fontsize=12, fontweight="bold")
    by_name = {}
    for ax, (name, label) in zip(axes.flat, PANELS):
        ax.grid(True, linestyle="--", color="gray", linewidth=1)
        ax.set_title(label, fontsize=10)
        for side in ax.spines.values():
            side.set_linewidth(1.2)
        ax.tick_params(labelsize=9)
        for tick in ax.get_xticklabels() + ax.get_yticklabels():
            tick.set_fontweight("bold")
        by_name[name] = ax
    return fig, by_name


def finish(fig, axes, xlabel, ylabel, filename, legend_in_panel=False, notes=None):
    """Label axes, add the legend, write notes, save the PNG."""
    handles, labels = [], []
    for name, ax in axes.items():
        ax.set_xlabel(xlabel, fontweight="bold")
        ax.set_ylabel(ylabel, fontweight="bold")
        ax.xaxis.set_major_formatter(FuncFormatter(kilo))
        if not ax.has_data():
            text = "no point finished within the deadline" if notes and notes.get(name) else "not run"
            ax.text(0.5, 0.5, text, transform=ax.transAxes, ha="center", color="gray", fontsize=11)
        if notes and notes.get(name):
            # Put the note under the panel title so that it never hides data points.
            ax.set_title(ax.get_title() + "\n" + notes[name], fontsize=8)
        for handle, label in zip(*ax.get_legend_handles_labels()):
            if label not in labels:
                handles.append(handle)
                labels.append(label)
        if legend_in_panel and ax.has_data():
            ax.legend(fontsize=7, loc="upper left", frameon=False)
    if not legend_in_panel and handles:
        fig.legend(handles, labels, loc="lower center", ncol=len(labels), frameon=True, fontsize=10,
                   prop={"weight": "bold"})
    fig.tight_layout(rect=(0, 0.06 if not legend_in_panel else 0, 1, 0.96))
    fig.savefig(OUT / filename, dpi=150)
    plt.close(fig)
    print("wrote", OUT / filename)


def timeout_notes(rows, x_key, harder_is_lower=False):
    """Per dataset, one short note naming, for each algorithm, the first point it did not finish.

    Points after that one were not run (SKIPPED) or timed out as well, so only the boundary is shown:
    'ULB TIMEOUT at 400K' for thresholds (harder = lower x), 'EIHI TIMEOUT at 29K' otherwise.
    """
    first = {}
    for row in rows:
        if row["status"] in ("OK", "SKIPPED"):
            continue
        x = number(row.get(x_key))
        key = (row["dataset"], row["algorithm"])
        better = x is not None and (key not in first or first[key][0] is None
                                    or (x > first[key][0] if harder_is_lower else x < first[key][0]))
        if key not in first or better:
            first[key] = (x, row["status"])
    notes = {}
    for (dataset, algorithm), (x, status) in sorted(first.items()):
        label = STYLE.get(algorithm, (algorithm,))[0].replace(" (ours)", "")
        where = kilo(x) if x is not None else "update 1"
        notes.setdefault(dataset, []).append(f"{label} {status} at {where}")
    # Two items per line keep the note inside the panel width.
    return {k: "\n".join(", ".join(v[i:i + 2]) for i in range(0, len(v), 2)) for k, v in notes.items()}


def draw(axes, rows, x_key, y_key, algorithms, style_override=None):
    """Plot OK points of each algorithm on each dataset panel."""
    for name, ax in axes.items():
        for algorithm in algorithms:
            points = sorted((number(r[x_key]), number(r[y_key])) for r in rows
                            if r["dataset"] == name and r["algorithm"] == algorithm
                            and r["status"] == "OK" and number(r[y_key]) is not None)
            if not points:
                continue
            label, colour, marker, style = (style_override or {}).get(algorithm, STYLE[algorithm])
            xs, ys = zip(*points)
            ax.plot(xs, ys, color=colour, marker=marker, linestyle=style, markersize=8, linewidth=1.4, label=label)


def figs_16_17():
    """Execution time and memory versus minimum utility: ULB, SUM, m-SUM, SUM-Safe."""
    rows = read("fig16_17_threshold.csv")
    if not rows:
        return
    algorithms = ["ulb-miner", "sum-original", "m-sum", "sum-safe"]
    notes = timeout_notes(rows, "min_utility", harder_is_lower=True)
    # Count thresholds where the SPMF SUM returned a different number of HUIs than m-SUM.
    for name, _ in PANELS:
        ref = {r["min_utility"]: r["hui"] for r in rows if r["dataset"] == name and r["algorithm"] == "m-sum" and r["status"] == "OK"}
        bad = [r for r in rows if r["dataset"] == name and r["algorithm"] == "sum-original" and r["status"] == "OK"
               and r["min_utility"] in ref and r["hui"] != ref[r["min_utility"]]]
        if bad:
            text = f"SUM (SPMF) misses HUIs at {len(bad)}/{len(ref)} thresholds"
            notes[name] = (notes.get(name, "") + "\n" + text).strip()
    for y_key, ylabel, fig_no in (("time_ms", "Time(ms)", 16), ("peak_mb", "Memory(MB)", 17)):
        fig, axes = grid_axes(f"Fig. {fig_no}  {'Execution time' if fig_no == 16 else 'Memory consumption'}")
        draw(axes, rows, "min_utility", y_key, algorithms)
        finish(fig, axes, "Minimum Utility Threshold", ylabel, f"fig{fig_no}.png", notes=notes)


def figs_19_24():
    """Per-update time and memory versus cumulative transactions."""
    rows = read("fig19_24_incremental.csv")
    if not rows:
        return
    black = {"sum-original": SUM_BLACK}
    groups = [(19, 20, "SUM and FHM-frequent", ["fhm-freq", "sum-original", "sum-safe"], {"sum-original": ("SUM", "black", "o", "-")}),
              (21, 22, "SUM and EIHI", ["sum-original", "eihi", "sum-safe"], black),
              (23, 24, "SUM, N-FHMDS, FHMDS", ["sum-original", "fhmds", "fhmds-naive", "sum-safe"], black)]
    for time_no, mem_no, title, algorithms, override in groups:
        subset = [r for r in rows if r["algorithm"] in algorithms]
        sub_notes = timeout_notes(subset, "transactions")
        for y_key, ylabel, fig_no, kind in (("time_ms", "Time(ms)", time_no, "Execution time"),
                                            ("peak_mb", "Memory(MB)", mem_no, "Memory consumption")):
            fig, axes = grid_axes(f"Fig. {fig_no}  {kind}: {title}")
            draw(axes, subset, "transactions", y_key, algorithms, override)
            finish(fig, axes, "No. of Transactions", ylabel, f"fig{fig_no}.png", legend_in_panel=True, notes=sub_notes)


def fig_18():
    """Items with RC >= 0 (main W) and items meeting min support, per update; black = distinct items."""
    rows = read("fig18_25_items.csv")
    if not rows:
        return
    fig, axes = grid_axes("Fig. 18  Items with positive reinduction counters and support")
    for name, ax in axes.items():
        data = [r for r in rows if r["dataset"] == name]
        if not data:
            continue
        x = [int(r["transactions"]) for r in data]
        width = (x[1] - x[0]) * 0.35 if len(x) > 1 else max(1, x[0] * 0.35)
        ax.bar([v - width / 2 for v in x], [int(r.get("rc_items_main_W") or r["rc_items_W150"]) for r in data], width, color="royalblue", label="Reinduction (RC >= 0)")
        ax.bar([v + width / 2 for v in x], [int(r["support_items"]) for r in data], width, color="orange", label="Support")
        ax.plot(x, [int(r["distinct_items"]) for r in data], "ks", markersize=7, label="Distinct items scanned")
    finish(fig, axes, "No. of Transactions", "No. of Items", "fig18.png")


def fig_25():
    """Items with RC >= 0 for W = 10, 50, 100, 150 after every update."""
    rows = read("fig18_25_items.csv")
    if not rows:
        return
    fig, axes = grid_axes("Fig. 25  Number of items with positive reinduction counters for varying window size")
    colours = {"10": "tab:blue", "50": "tab:green", "100": "tab:red", "150": "black"}
    markers = {"10": "o", "50": "s", "100": "^", "150": "p"}
    for name, ax in axes.items():
        data = [r for r in rows if r["dataset"] == name]
        if not data:
            continue
        x = [int(r["transactions"]) for r in data]
        for w in ("10", "50", "100", "150"):
            ax.plot(x, [int(r["rc_items_W" + w]) for r in data], color=colours[w], marker=markers[w], label=f"W = {w}")
    finish(fig, axes, "No. of Transactions", "No. of Items (RC >= 0)", "fig25.png")


def figs_26_27():
    """Time and memory versus window size W."""
    rows = read("fig26_27_window.csv")
    if not rows:
        return
    algorithms = ["sum-original", "m-sum", "sum-safe"]
    override = {"sum-original": SUM_BLACK, "m-sum": ("m-SUM", "gray", "p", "-")}
    notes = timeout_notes(rows, "window")
    for y_key, ylabel, fig_no, kind in (("time_ms", "Time(ms)", 26, "execution time"), ("peak_mb", "Memory(MB)", 27, "memory (in MB)")):
        fig, axes = grid_axes(f"Fig. {fig_no}  Scalability of SUM: {kind}")
        draw(axes, rows, "window", y_key, algorithms, override)
        for ax in axes.values():
            ax.set_xticks([10, 50, 100, 150])
        finish(fig, axes, "Window Size", ylabel, f"fig{fig_no}.png", notes=notes)


if __name__ == "__main__":
    figs_16_17()
    fig_18()
    figs_19_24()
    fig_25()
    figs_26_27()
