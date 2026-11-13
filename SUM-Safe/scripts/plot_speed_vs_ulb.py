"""Line graph of runtime vs. threshold for the algorithms in one or more benchmark folders.

Usage:
    python scripts/plot_speed_vs_ulb.py OUTPUT.png FOLDER [FOLDER ...]

Each FOLDER is an output folder of `run.cmd benchmark` (it must contain summary.csv).
One panel per folder (dataset); x = minimum utility threshold (% of total utility),
y = median total runtime over the successful repeats (log scale), whiskers = min..max.
A threshold whose runs all failed (TIMEOUT/OOM/ERROR) is not drawn and is listed under the panel.
Needs Python 3 and matplotlib.
"""
from pathlib import Path
import csv
import sys

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

ROOT = Path(__file__).resolve().parents[1]

# label, colour, marker, line style for each algorithm name used by RunBaseline
STYLE = {
    "sum-safe": ("SUM-Safe", "tab:orange", "s", "-"),
    "ulb-miner": ("ULB-Miner", "tab:blue", "o", "-"),
    "m-sum": ("m-SUM", "black", "p", "--"),
    "sum-original": ("SUM (SPMF)", "tab:green", "v", "--"),
    "efim": ("EFIM", "tab:red", "^", ":"),
    "fhm": ("FHM", "tab:purple", "D", ":"),
}


def resolve(path_text):
    """Return an absolute path; relative paths are taken from the SUM-Safe folder."""
    path = Path(path_text)
    return path if path.is_absolute() else ROOT / path


def read_summary(folder):
    """Read summary.csv and return (dataset name, {algorithm: [(percent, med, lo, hi), ...]}, failures)."""
    series, failures, dataset = {}, [], folder.name
    with (folder / "summary.csv").open(newline="", encoding="utf-8") as stream:
        for row in csv.DictReader(stream):
            dataset = row["dataset"].split("_")[0].split(".")[0].capitalize()
            percent = float(row["percent"])
            if row["median_total_ms"] == "":
                # No successful repeat at this threshold: remember why, draw nothing.
                failures.append(f"{row['algorithm']} @ {row['percent']}%: {row['statuses']}")
                continue
            values = [float(row[k]) / 1000 for k in ("median_total_ms", "min_total_ms", "max_total_ms")]
            series.setdefault(row["algorithm"], []).append((percent, *values))
    for points in series.values():
        points.sort()
    return dataset, series, failures


def main():
    """Draw one runtime panel per benchmark folder and save the figure."""
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    output = resolve(sys.argv[1])
    folders = [resolve(arg) for arg in sys.argv[2:]]
    fig, axes = plt.subplots(1, len(folders), figsize=(5.2 * len(folders), 4.4), squeeze=False)
    handles = {}
    for axis, folder in zip(axes[0], folders):
        dataset, series, failures = read_summary(folder)
        for algorithm, points in series.items():
            label, colour, marker, style = STYLE.get(algorithm, (algorithm, None, "x", "-"))
            xs = [p[0] for p in points]
            med = [p[1] for p in points]
            lower = [p[1] - p[2] for p in points]
            upper = [p[3] - p[1] for p in points]
            line = axis.errorbar(xs, med, yerr=[lower, upper], color=colour, marker=marker,
                                 linestyle=style, linewidth=1.8, markersize=6, capsize=3, label=label)
            handles[label] = line
        axis.set_yscale("log")
        axis.set_title(dataset, fontweight="bold")
        axis.set_xlabel("Minimum utility threshold (%)", fontweight="bold")
        axis.set_ylabel("Runtime (s, log scale)", fontweight="bold")
        axis.grid(True, which="both", linestyle="--", alpha=0.4)
        if failures:
            axis.text(0.02, 0.02, "Not drawn:\n" + "\n".join(failures), transform=axis.transAxes,
                      fontsize=7, va="bottom", color="dimgray")
    fig.legend(handles.values(), handles.keys(), loc="upper center", ncol=min(len(handles), 5), frameon=False)
    rows = (len(handles) + 4) // 5
    fig.tight_layout(rect=(0, 0, 1, 1 - 0.07 * rows))
    output.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(output, dpi=160)
    print("Wrote", output)


if __name__ == "__main__":
    main()
