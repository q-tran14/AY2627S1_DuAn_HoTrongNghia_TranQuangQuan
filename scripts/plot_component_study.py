"""Figures and summary tables for the final-term study written by `run.cmd components`.

Usage:  python scripts/plot_component_study.py [resultFolder]   (default results/local/components)
Needs Python 3 and matplotlib. Writes <resultFolder>/figures/*.png and two summary CSV files.

Component part (components.csv): SUM-Safe variants that each replace one component
(search strategy, item order, pruning strategies, data structure). Values are medians over the
repeats that finished; a point that missed the deadline (or was skipped after one) is not drawn
and is listed under the panel title.

Incremental part (incremental.csv): SUM-Safe, IM-HUI (ETASR 2025) and EIHI (2015) on equal batches.
"""
from pathlib import Path
import csv
import statistics
import sys

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.ticker import FuncFormatter

ROOT = Path(__file__).resolve().parents[1]
FOLDER = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "results/local/components"
if not FOLDER.is_absolute():
    FOLDER = ROOT / FOLDER
OUT = FOLDER / "figures"
OUT.mkdir(parents=True, exist_ok=True)

DATASETS = ["chess", "mushroom", "foodmart", "connect"]
# variant -> (label, colour, marker, linestyle)
VARIANTS = {
    "default": ("default (DFS, TWU order, TWU+RU, arrays)", "black", "o", "-"),
    "bfs": ("BFS instead of DFS", "tab:blue", "s", "--"),
    "order-id": ("item order: ID", "tab:orange", "^", "-"),
    "order-utility": ("item order: utility (as SUM)", "tab:red", "v", "-"),
    "no-twu": ("no TWU filter", "tab:green", "D", ":"),
    "no-ru": ("no RU pruning", "tab:purple", "P", "-"),
    "no-pruning": ("no TWU, no RU", "tab:brown", "X", "-"),
    "map-id": ("HashMap+BitSet, ID order", "tab:gray", "*", "--"),
}
ALGOS = {
    "sum-safe": ("SUM-Safe (ours)", "darkorange", "s", "-"),
    "im-hui": ("IM-HUI (2025)", "tab:blue", "o", "-"),
    "eihi": ("EIHI (2015)", "tab:green", "^", "--"),
}


def read(name):
    """Rows of a CSV file, or [] if missing."""
    path = FOLDER / name
    if not path.exists():
        return []
    with path.open(newline="", encoding="utf-8") as stream:
        return list(csv.DictReader(stream))


def num(value):
    """Float of a cell, or None."""
    return float(value) if value not in (None, "") else None


def kilo(x, _pos=None):
    """Tick label: 500000 -> 500K, 16000000 -> 16M."""
    if abs(x) >= 1e6:
        return f"{x / 1e6:g}M"
    if abs(x) >= 1e3:
        return f"{x / 1e3:g}K"
    return f"{x:g}"


def grid(title):
    """2x2 figure with dashed grid, panels keyed by dataset."""
    fig, axes = plt.subplots(2, 2, figsize=(11, 9))
    fig.suptitle(title, fontsize=12, fontweight="bold")
    panels = {}
    for ax, (letter, name) in zip(axes.flat, zip("abcd", DATASETS)):
        ax.grid(True, linestyle="--", color="gray", alpha=0.7)
        ax.set_title(f"({letter}) {name.capitalize()}", fontsize=10)
        panels[name] = ax
    return fig, panels


def save(fig, panels, xlabel, ylabel, filename, notes=None, legend_cols=4, logy=False):
    """Label, add a shared legend and notes, save."""
    handles, labels = [], []
    for name, ax in panels.items():
        ax.set_xlabel(xlabel, fontweight="bold")
        ax.set_ylabel(ylabel, fontweight="bold")
        ax.xaxis.set_major_formatter(FuncFormatter(kilo))
        if logy:
            ax.set_yscale("log")
        if not ax.has_data():
            ax.text(0.5, 0.5, "no finished run", transform=ax.transAxes, ha="center", color="gray")
        if notes and notes.get(name):
            ax.set_title(ax.get_title() + "\n" + notes[name], fontsize=8)
        for h, l in zip(*ax.get_legend_handles_labels()):
            if l not in labels:
                handles.append(h)
                labels.append(l)
    if handles:
        fig.legend(handles, labels, loc="lower center", ncol=legend_cols, fontsize=9, frameon=True)
    fig.tight_layout(rect=(0, 0.08, 1, 0.96))
    fig.savefig(OUT / filename, dpi=150)
    plt.close(fig)
    print("wrote", OUT / filename)


def medians(rows, keys, value):
    """Median of `value` over OK rows grouped by the tuple of `keys`."""
    groups = {}
    for r in rows:
        if r["status"] == "OK" and num(r[value]) is not None:
            groups.setdefault(tuple(r[k] for k in keys), []).append(num(r[value]))
    return {k: statistics.median(v) for k, v in groups.items()}


def failures(rows, name_key, x_key, x_fmt=kilo):
    """Per dataset, 'variant: TIMEOUT at x' for the first failed (non-skipped) point of each name."""
    first = {}
    for r in rows:
        if r["status"] in ("OK", "SKIPPED"):
            continue
        key = (r["dataset"], r[name_key])
        x = num(r[x_key])
        if key not in first:
            first[key] = (x, r["status"])
    notes = {}
    for (dataset, name), (x, status) in sorted(first.items()):
        where = x_fmt(x) if x is not None else "update 1"
        notes.setdefault(dataset, []).append(f"{name} {status} at {where}")
    return {k: "\n".join(", ".join(v[i:i + 3]) for i in range(0, len(v), 3)) for k, v in notes.items()}


def component_figures():
    """Time / memory / joins versus minimum utility, and the slowdown bar chart."""
    rows = read("components.csv")
    if not rows:
        return
    notes = failures(rows, "variant", "min_utility")
    for value, ylabel, filename, logy in (("time_ms", "Time (ms)", "comp_time.png", True),
                                          ("peak_mb", "Peak heap (MB)", "comp_memory.png", False),
                                          ("joins", "Joins (list intersections)", "comp_joins.png", True)):
        med = medians(rows, ("dataset", "variant", "min_utility"), value)
        fig, panels = grid(f"Component study: {ylabel} vs. minimum utility (median of repeats)")
        for name, ax in panels.items():
            for variant, (label, colour, marker, style) in VARIANTS.items():
                pts = sorted((float(x), y) for (d, v, x), y in med.items() if d == name and v == variant)
                if pts:
                    xs, ys = zip(*pts)
                    ax.plot(xs, ys, color=colour, marker=marker, linestyle=style, label=label)
        save(fig, panels, "Minimum utility", ylabel, filename, notes, logy=logy)

    # Slowdown relative to the default at the lowest threshold where the default finished.
    time = medians(rows, ("dataset", "variant", "min_utility"), "time_ms")
    fig, ax = plt.subplots(figsize=(12, 5.5))
    width = 0.8 / len(VARIANTS)
    deadline_rows = []
    for di, name in enumerate(DATASETS):
        ok = [float(x) for (d, v, x) in time if d == name and v == "default"]
        if not ok:
            continue
        x0 = min(ok)
        base = time[next(k for k in time if k[0] == name and k[1] == "default" and float(k[2]) == x0)]
        for vi, (variant, (label, colour, _m, _s)) in enumerate(VARIANTS.items()):
            key = next((k for k in time if k[0] == name and k[1] == variant and float(k[2]) == x0), None)
            pos = di + (vi - len(VARIANTS) / 2 + 0.5) * width
            if key is None:
                ax.bar(pos, 0, width, color=colour)
                ax.text(pos, 1, "×", ha="center", va="bottom", fontsize=9, color=colour)
                deadline_rows.append(f"{name}/{variant}")
                continue
            ax.bar(pos, time[key] / base, width, color=colour, label=label if di == 0 else None)
        ax.text(di, -0.12, f"minUtil={kilo(x0)}", ha="center", va="top", fontsize=8, transform=ax.get_xaxis_transform())
    ax.set_xticks(range(len(DATASETS)))
    ax.set_xticklabels([d.capitalize() for d in DATASETS], fontweight="bold")
    ax.set_yscale("log")
    ax.axhline(1, color="black", linewidth=1)
    ax.set_ylabel("Time / time of default (log)", fontweight="bold")
    ax.set_title("Contribution of each component: slowdown when it is replaced (× = missed the deadline)",
                 fontsize=11, fontweight="bold")
    ax.grid(True, axis="y", linestyle="--", alpha=0.7)
    handles, labels = ax.get_legend_handles_labels()
    for variant, (label, colour, _m, _s) in VARIANTS.items():
        if label not in labels:
            handles.append(plt.Rectangle((0, 0), 1, 1, color=colour))
            labels.append(label)
    fig.legend(handles, labels, loc="lower center", ncol=4, fontsize=9)
    fig.tight_layout(rect=(0, 0.12, 1, 1))
    fig.savefig(OUT / "comp_slowdown.png", dpi=150)
    plt.close(fig)
    print("wrote", OUT / "comp_slowdown.png")

    # Summary table: median time, memory, joins and status per point.
    summary = [["dataset", "min_utility", "variant", "ok_runs", "runs", "median_time_ms", "median_peak_mb",
                "median_joins", "hui", "statuses"]]
    keys = sorted({(r["dataset"], r["min_utility"], r["variant"]) for r in rows},
                  key=lambda k: (DATASETS.index(k[0]) if k[0] in DATASETS else 99, float(k[1]), list(VARIANTS).index(k[2])))
    for k in keys:
        group = [r for r in rows if (r["dataset"], r["min_utility"], r["variant"]) == k]
        ok = [r for r in group if r["status"] == "OK"]
        def med(col):
            vals = [num(r[col]) for r in ok if num(r[col]) is not None]
            return f"{statistics.median(vals):.3f}" if vals else ""
        summary.append([*k, len(ok), len(group), med("time_ms"), med("peak_mb"), med("joins"),
                        ok[0]["hui"] if ok else "", "|".join(sorted({r["status"] for r in group}))])
    with (FOLDER / "components_summary.csv").open("w", newline="", encoding="utf-8") as stream:
        csv.writer(stream).writerows(summary)
    print("wrote", FOLDER / "components_summary.csv")


def incremental_figures():
    """Per-update time and memory, and total time over all updates."""
    rows = read("incremental.csv")
    if not rows:
        return
    notes = failures(rows, "algorithm", "transactions")
    for value, ylabel, filename in (("time_ms", "Time per update (ms)", "inc_time.png"),
                                    ("peak_mb", "Peak heap per update (MB)", "inc_memory.png")):
        med = medians(rows, ("dataset", "algorithm", "transactions"), value)
        fig, panels = grid(f"Incremental comparison: {ylabel} (median of repeats)")
        for name, ax in panels.items():
            for algo, (label, colour, marker, style) in ALGOS.items():
                pts = sorted((float(x), y) for (d, a, x), y in med.items() if d == name and a == algo)
                if pts:
                    xs, ys = zip(*pts)
                    ax.plot(xs, ys, color=colour, marker=marker, linestyle=style, markersize=8, label=label)
        save(fig, panels, "No. of transactions", ylabel, filename, notes, legend_cols=3)

    # Total time of all updates (only runs where every update finished).
    totals = {}
    for (dataset, algo, rep) in {(r["dataset"], r["algorithm"], r["repeat"]) for r in rows}:
        run = [r for r in rows if (r["dataset"], r["algorithm"], r["repeat"]) == (dataset, algo, rep)]
        if run and all(r["status"] == "OK" for r in run):
            totals.setdefault((dataset, algo), []).append(sum(num(r["time_ms"]) for r in run))
    fig, ax = plt.subplots(figsize=(10, 5))
    width = 0.8 / len(ALGOS)
    summary = [["dataset", "algorithm", "complete_runs", "median_total_ms"]]
    for di, name in enumerate(DATASETS):
        for ai, (algo, (label, colour, _m, _s)) in enumerate(ALGOS.items()):
            pos = di + (ai - len(ALGOS) / 2 + 0.5) * width
            vals = totals.get((name, algo))
            if vals:
                ax.bar(pos, statistics.median(vals), width, color=colour, label=label if di == 0 else None)
                summary.append([name, algo, len(vals), f"{statistics.median(vals):.3f}"])
            else:
                ax.text(pos, 1, "×", ha="center", va="bottom", color=colour)
                summary.append([name, algo, 0, ""])
    ax.set_xticks(range(len(DATASETS)))
    ax.set_xticklabels([d.capitalize() for d in DATASETS], fontweight="bold")
    ax.set_yscale("log")
    ax.set_ylabel("Total time of all updates (ms, log)", fontweight="bold")
    ax.set_title("Incremental comparison: total time (× = an update missed the deadline)", fontsize=11, fontweight="bold")
    ax.grid(True, axis="y", linestyle="--", alpha=0.7)
    ax.legend(fontsize=9)
    fig.tight_layout()
    fig.savefig(OUT / "inc_total.png", dpi=150)
    plt.close(fig)
    print("wrote", OUT / "inc_total.png")
    with (FOLDER / "incremental_summary.csv").open("w", newline="", encoding="utf-8") as stream:
        csv.writer(stream).writerows(summary)
    print("wrote", FOLDER / "incremental_summary.csv")


if __name__ == "__main__":
    component_figures()
    incremental_figures()
