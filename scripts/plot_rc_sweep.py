"""Effect of a finite reinduction window W (maxR) on runtime and on the HUI set.

Usage:
    python scripts/plot_rc_sweep.py OUTPUT.png RC_FOLDER [RC_FOLDER ...]

Each RC_FOLDER (for example results/local/rc-chess) contains
    ulb/        a `run.cmd benchmark ... ulb-miner keepOutputs=true` folder (no reinduction)
    W<w>/       one `run.cmd benchmark ... sum-safe,m-sum keepOutputs=true maxR=<w>` folder per window
The script reads the kept HUI files, checks for every W that
    * SUM-Safe(W) is a subset of ULB-Miner's HUI set with identical utilities, and
    * SUM-Safe(W) equals m-SUM(W) (same task: HUIs whose items are all active),
writes <RC_FOLDER>/rc_comparison.csv and draws two rows of panels:
runtime vs W and number of HUIs vs W, with ULB-Miner as a horizontal reference line.
Needs Python 3 and matplotlib.
"""
from pathlib import Path
import csv
import re
import sys

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

ROOT = Path(__file__).resolve().parents[1]
STYLE = {"sum-safe": ("SUM-Safe", "tab:orange", "s", "-"),
         "m-sum": ("m-SUM (ULB + RC)", "black", "p", "--")}


def resolve(text):
    """Return an absolute path; relative paths start at the SUM-Safe folder."""
    path = Path(text)
    return path if path.is_absolute() else ROOT / path


def read_runs(folder):
    """Return {algorithm: row} from runs.csv of one benchmark folder (last row wins)."""
    with (folder / "runs.csv").open(newline="", encoding="utf-8") as stream:
        return {row["algorithm"]: row for row in csv.DictReader(stream)}


def read_hui(folder, algorithm):
    """Return {sorted item tuple: utility} from the kept final output of one algorithm, or None."""
    runs = sorted((folder / "work").glob(f"*-{algorithm}-r*"))
    if not runs:
        return None
    outputs = sorted(runs[-1].glob("output-*.txt"))
    if not outputs:
        return None
    result = {}
    with outputs[-1].open(encoding="utf-8") as stream:
        for line in stream:
            # Same canonical form as RunBaseline: sort items, keep the first token after #UTIL:.
            if "#UTIL:" not in line or line.startswith("@"):
                continue
            items, rest = line.split("#UTIL:", 1)
            key = tuple(sorted(int(i) for i in items.split()))
            result[key] = float(rest.split()[0])
    return result


def analyse(rc_folder):
    """Compare every W with ULB-Miner; return (dataset name, ULB row, list of per-W records)."""
    ulb_row = read_runs(rc_folder / "ulb")["ulb-miner"]
    ulb_set = read_hui(rc_folder / "ulb", "ulb-miner")
    records = []
    for folder in rc_folder.glob("W*"):
        w = int(re.sub(r"\D", "", folder.name))
        runs = read_runs(folder)
        safe = read_hui(folder, "sum-safe")
        msum = read_hui(folder, "m-sum")
        for algorithm in ("sum-safe", "m-sum"):
            row = runs.get(algorithm, {})
            records.append({"W": w, "algorithm": algorithm, "status": row.get("status", "MISSING"),
                            "total_ms": row.get("total_ms", ""), "hui": row.get("hui", "")})
        if safe is not None and ulb_set is not None:
            # Subset check: every SUM-Safe HUI must be a ULB HUI with the same utility.
            subset = all(k in ulb_set and ulb_set[k] == v for k, v in safe.items())
            for r in records[-2:]:
                r["subset_of_ulb_same_utility"] = subset
                r["removed_vs_ulb"] = len(ulb_set) - len(safe)
                r["removed_pct"] = round(100 * (len(ulb_set) - len(safe)) / len(ulb_set), 2) if ulb_set else 0
                r["sum_safe_equals_msum"] = (safe == msum) if msum is not None else ""
    records.sort(key=lambda r: (r["W"], r["algorithm"]))
    dataset = ulb_row["dataset"].split("_")[0].split(".")[0].capitalize()
    columns = ["W", "algorithm", "status", "total_ms", "hui", "removed_vs_ulb", "removed_pct",
               "subset_of_ulb_same_utility", "sum_safe_equals_msum"]
    with (rc_folder / "rc_comparison.csv").open("w", newline="", encoding="utf-8") as stream:
        writer = csv.DictWriter(stream, fieldnames=columns, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(records)
    return dataset, ulb_row, records


def main():
    """Draw runtime and HUI-count panels for every RC folder."""
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    output = resolve(sys.argv[1])
    folders = [resolve(a) for a in sys.argv[2:]]
    fig, axes = plt.subplots(2, len(folders), figsize=(5.2 * len(folders), 8), squeeze=False)
    handles = {}
    for column, folder in enumerate(folders):
        dataset, ulb, records = analyse(folder)
        time_axis, hui_axis = axes[0][column], axes[1][column]
        for algorithm, (label, colour, marker, style) in STYLE.items():
            ok = [r for r in records if r["algorithm"] == algorithm and r["status"] == "OK"]
            xs = [r["W"] for r in ok]
            handles[label] = time_axis.plot(xs, [float(r["total_ms"]) / 1000 for r in ok], color=colour,
                                            marker=marker, linestyle=style, linewidth=1.8, label=label)[0]
            hui_axis.plot(xs, [int(r["hui"]) for r in ok], color=colour, marker=marker, linestyle=style, linewidth=1.8)
        # ULB-Miner has no reinduction counter: one value, drawn as a reference line.
        handles["ULB-Miner (no RC)"] = time_axis.axhline(float(ulb["total_ms"]) / 1000, color="tab:blue",
                                                         linestyle=":", linewidth=2, label="ULB-Miner (no RC)")
        hui_axis.axhline(int(ulb["hui"]), color="tab:blue", linestyle=":", linewidth=2)
        title = f"{dataset} (minUtil = {ulb['percent']}%)"
        for axis, ylabel in ((time_axis, "Runtime (s, log scale)"), (hui_axis, "Number of HUIs")):
            axis.set_xscale("log")
            axis.set_title(title, fontweight="bold")
            axis.set_xlabel("Reinduction window W = maxR (log scale)", fontweight="bold")
            axis.set_ylabel(ylabel, fontweight="bold")
            axis.grid(True, which="both", linestyle="--", alpha=0.4)
        time_axis.set_yscale("log")
    fig.legend(handles.values(), handles.keys(), loc="upper center", ncol=len(handles), frameon=False)
    fig.tight_layout(rect=(0, 0, 1, 0.95))
    output.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(output, dpi=160)
    print("Wrote", output)


if __name__ == "__main__":
    main()
