"""Turns a results directory of run-linux.sh into the tables and charts of BENCHMARKS.md.

python3 benchmarks/report.py target/jmh-<date>                                       # print the tables
python3 benchmarks/report.py target/jmh-<date> --write BENCHMARKS.md --write README.md  # fill the marked tables

A document marks a table with <!-- report:NAME --> and <!-- /report -->; --write replaces what is between them.
The charts go to benchmarks/charts/ either way.
"""

import json
import re
import sys
from html import escape
from pathlib import Path

args = sys.argv[1:]
if not args or args[0].startswith("-"):
    sys.exit(__doc__)
results = Path(args[0])
targets = [Path(args[i + 1]) for i, arg in enumerate(args) if arg == "--write"]
charts = Path(__file__).parent / "charts"

SCHEMES = {
    "light": dict(text="#11151a", muted="#56606c", line="#aab4bf", accent="#52b6ea", other="#8a96a3"),
    "dark": dict(text="#f1f3f5", muted="#959fab", line="#3f4a57", accent="#52b6ea", other="#667382"),
}
NO_BREAK = " "
NS = {"ns/op": 1, "us/op": 1e3, "ms/op": 1e6, "s/op": 1e9}

LIBRARIES = [
    ("metrics4s", "**metrics4s**"),
    ("prometheus", "Prometheus client"),
    ("micrometer", "Micrometer"),
    ("opentelemetry", "OpenTelemetry"),
]
RUNTIMES = [("cats-effect", "cats-effect"), ("zio", "ZIO"), ("rapid", "rapid"), ("kyo", "Kyo")]


def load(suite):
    path = results / f"{suite}.json"
    if not path.exists():
        print(f"{path} is missing, so its tables stay as they are", file=sys.stderr)
        return None
    found = {}
    for row in json.loads(path.read_text()):
        metric = row["primaryMetric"]
        unit = NS[metric["scoreUnit"]]
        params = row.get("params", {})
        key = (row["benchmark"].rsplit(".", 1)[1], *(params[name] for name in sorted(params)))
        found[key] = dict(
            time=metric["score"] * unit,
            error=metric["scoreError"] * unit,
            memory=row["secondaryMetrics"]["gc.alloc.rate.norm"]["score"],
        )
    return found


def digits(value):
    return f"{value:,.0f}" if value >= 100 else f"{value:.1f}" if value >= 10 else f"{value:.2f}"


def scaled(value, steps):
    size, unit = next((step for step in steps if value >= step[0]), steps[-1])
    return f"{digits(value / size)} {unit}"


def time(value):
    return scaled(value, [(1e6, "ms"), (1e3, "µs"), (1, "ns")])


def size(value):
    if value < 0.5:
        return "0 B"
    if value < 1 << 10:
        return f"{value:.0f} B"
    return scaled(value, [(1 << 20, "MB"), (1 << 10, "KB")])


def table(corner, columns, rows):
    lines = [f"| {corner} | {' | '.join(columns)} |", f"| --- |{' ---: |' * len(columns)}"]
    for name, cells in rows:
        lines.append(f"| {name} | {' | '.join(cell.replace(' ', NO_BREAK) for cell in cells)} |")
    return "\n".join(lines)


def cell(found, key, measure):
    value = found.get(key)
    if value is None:
        return "—"
    return time(value["time"]) if measure == "time" else size(value["memory"])


def chart(name, title, description, panels):
    width, left, right, bar, step = 480, 176, 72, 18, 30
    for scheme, ink in SCHEMES.items():
        y, body = 26, []
        for heading, rows in panels:
            body.append(f'<text x="0" y="{y}" font-size="15" font-weight="600" fill="{ink["text"]}">{escape(heading)}</text>')
            top = y + 14
            longest = max(value for _, value in rows)
            for i, (label, value) in enumerate(rows):
                row = top + i * step
                ours = label == "metrics4s"
                length = max(4, value / longest * (width - left - right))
                weight = ' font-weight="600"' if ours else ""
                body.append(f'<text x="{left - 12}" y="{row + 14}" text-anchor="end" font-size="15"{weight} fill="{ink["text"]}">{escape(label)}</text>')
                body.append(
                    f'<path d="M{left} {row}h{length - 4:.1f}a4 4 0 0 1 4 4v{bar - 8}a4 4 0 0 1 -4 4H{left}z" fill="{ink["accent" if ours else "other"]}"/>'
                )
                body.append(f'<text x="{left + length + 8:.1f}" y="{row + 14}" font-size="15"{weight} fill="{ink["text"]}">{escape(time(value))}</text>')
            bottom = top + len(rows) * step - (step - bar)
            body.append(f'<path d="M{left} {top - 4}V{bottom + 4}" stroke="{ink["line"]}"/>')
            y = bottom + 46
        height = y - 34
        svg = (
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}" width="{width}" height="{height}" role="img" '
            f"font-family=\"'IBM Plex Sans', 'Segoe UI', Helvetica, Arial, sans-serif\">\n"
            f"<title>{escape(title)}</title>\n<desc>{escape(description)}</desc>\n" + "\n".join(body) + "\n</svg>\n"
        )
        charts.mkdir(exist_ok=True)
        (charts / f"{name}-{scheme}.svg").write_text(svg, encoding="utf8", newline="\n")


tables = {}

record = load("Record")
if record:
    operations = [
        ("countWithoutLabels", "Count, no labels"),
        ("countWithTwoLabels", "Count with two labels"),
        ("observeHistogram", "Observe a histogram with two labels"),
        ("setGauge", "Set a gauge"),
        ("recordHttpRequest", "Record one HTTP request"),
    ]
    contended = [
        ("countWithTwoLabelsOnEightThreads", "Count with two labels"),
        ("observeHistogramOnEightThreads", "Observe a histogram with two labels"),
    ]
    columns = [label for _, label in LIBRARIES]
    for name, rows in (("record", operations), ("contention", contended)):
        for measure in ("time", "memory"):
            body = [(title, [cell(record, (op, library), measure) for library, _ in LIBRARIES]) for op, title in rows]
            tables[f"{name}-{measure}"] = table("Operation", columns, body)

    panels = []
    for op, heading in (("countWithTwoLabels", "Count with two labels"), ("recordHttpRequest", "Record one HTTP request")):
        if all((op, library) in record for library, _ in LIBRARIES):
            panels.append((heading, [(label.strip("*"), record[(op, library)]["time"]) for library, label in LIBRARIES]))
    if panels:
        chart(
            "record",
            "Recording on the hot path, one thread",
            "Time of one update for metrics4s, the Prometheus client, Micrometer and OpenTelemetry. Shorter bars are better.",
            panels,
        )

scrape = load("Scrape")
if scrape:
    sizes = {}
    log = results / "Scrape.log"
    if log.exists():
        for library, content, length in re.findall(r"Scrape size: (\S+) (\S+) (\d+) bytes", log.read_text(errors="replace")):
            sizes[(library, content)] = int(length)
    columns = []
    for content, title in (("counters", "1,000 counters"), ("histograms", "200 histograms")):
        columns += [f"{title}: time", f"{title}: memory", f"{title}: text"]
    body = []
    for library, label in LIBRARIES:
        cells = []
        for content in ("counters", "histograms"):
            cells += [
                cell(scrape, ("scrape", content, library), "time"),
                cell(scrape, ("scrape", content, library), "memory"),
                size(sizes[(library, content)]) if (library, content) in sizes else "—",
            ]
        body.append((label, cells))
    tables["scrape"] = table("Library", columns, body)

labels = load("Labels")
if labels:
    options = [
        ("oneEnumLabel", "One label from an enum"),
        ("twoEnumLabels", "Two labels from enums, in a named tuple"),
        ("twoEnumLabelsInCaseClass", "The same two labels in a case class"),
        ("twoEnumLabelsLookedUp", "The same two labels with pre-creation turned off"),
        ("labelListedAtStartup", "One label listed at startup, 100 values"),
        ("boundedLabel", "One bounded label"),
        ("prometheusDataPointInField", "For reference: a Prometheus client series kept in a field"),
    ]
    body = [(title, [cell(labels, (op,), "time"), cell(labels, (op,), "memory")]) for op, title in options]
    tables["labels"] = table("Labels", ["Time", "Memory"], body)
    snapshot = [
        ("replaceSnapshot", "`replace` with a map of 1,000 values"),
        ("setEachValue", "`set` for each of the 1,000 values"),
    ]
    body = [(title, [cell(labels, (op,), "time"), cell(labels, (op,), "memory")]) for op, title in snapshot]
    tables["snapshot"] = table("Update", ["Time", "Memory"], body)

runtime = load("Runtime")
if runtime:
    calls = [
        ("alone", "The effect alone"),
        ("count", "Count with two labels"),
        ("timed", "Time the effect into a histogram"),
    ]
    for measure in ("time", "memory"):
        body = [(title, [cell(runtime, (op, stack), measure) for stack, _ in RUNTIMES]) for op, title in calls]
        tables[f"runtimes-{measure}"] = table("Per call", [label for _, label in RUNTIMES], body)
    for name, ours, theirs, label in (
        ("zio-metrics", "zio", "zio-metrics", "ZIO metrics"),
        ("cats-by-hand", "cats-effect", "cats-effect-prometheus", "Prometheus client by hand"),
    ):
        body = [
            (title, [cell(runtime, (op, stack), measure) for measure in ("time", "memory") for stack in (ours, theirs)])
            for op, title in calls
        ]
        columns = ["**metrics4s**: time", f"{label}: time", "**metrics4s**: memory", f"{label}: memory"]
        tables[name] = table("Per call", columns, body)

if record and scrape:
    readme = [
        ("Count with two labels", lambda library: cell(record, ("countWithTwoLabels", library), "time")),
        ("Observe a histogram", lambda library: cell(record, ("observeHistogram", library), "time")),
        ("Record one HTTP request", lambda library: cell(record, ("recordHttpRequest", library), "time")),
        ("Scrape 1,000 counters", lambda library: cell(scrape, ("scrape", "counters", library), "time")),
    ]
    tables["readme"] = table("Operation", [label for _, label in LIBRARIES], [(title, [shown(library) for library, _ in LIBRARIES]) for title, shown in readme])

if not targets:
    for name, text in tables.items():
        print(f"{name}\n\n{text}\n")

marker = re.compile(r"(<!-- report:([a-z-]+) -->)(.*?)(<!-- /report -->)", re.S)
for target in targets:
    raw = target.read_bytes().decode("utf8")
    newline = "\r\n" if "\r\n" in raw else "\n"
    text = raw.replace("\r\n", "\n")
    seen = set()

    def fill(match):
        seen.add(match.group(2))
        if match.group(2) not in tables:
            return match.group(0)
        return f"{match.group(1)}\n{tables[match.group(2)]}\n{match.group(4)}"

    text = marker.sub(fill, text)
    target.write_bytes(text.replace("\n", newline).encode("utf8"))
    filled = sorted(seen & tables.keys())
    print(f"{target}: filled {', '.join(filled) or 'nothing'}")
    for name in sorted(seen - tables.keys()):
        print(f"{target}: no results for {name}", file=sys.stderr)
