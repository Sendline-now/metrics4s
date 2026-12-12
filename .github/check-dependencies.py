import json
import re
import sys
import urllib.request
from pathlib import Path

groups = {name: set() for name in ("application", "test", "build")}
root = Path("target/out/jvm")
artifact = re.compile(r"maven2/([^,]+?)/([^/]+)/([^/]+)/[^/,]+\.jar")

versions = dict(re.findall(r'val (scala3(?:Next)?)\s*=\s*"([^"]+)"',
                           Path("project/Dependencies.scala").read_text(encoding="utf8")))

for path in root.glob("scala-*/metrics4s-*/streams/*/*Classpath/_global/streams/export"):
    module, _, scope, task = path.parts[-7:-3]
    scala = versions["scala3Next" if module == "metrics4s-it" else "scala3"]
    if path.parts[-8] != "scala-" + scala or scope not in {"compile", "test"}:
        continue
    if module == "metrics4s-it":
        if task != "fullClasspath" or scope != "test":
            continue
    elif task != "externalDependencyClasspath":
        continue
    group = "test" if scope == "test" or module == "metrics4s-benchmarks" else "application"
    if module == "metrics4s-build":
        group = "build"
    for org, name, version in artifact.findall(path.read_text(encoding="utf8").replace("\\", "/")):
        groups[group].add((org.replace("/", ".") + ":" + name, version))

if not all(groups.values()):
    sys.exit("Missing classpaths. Resolve Test/compile and it/testOnly first.")

version = Path("project/build.properties").read_text().split("sbt.version=")[1].strip()
groups["application"].add(("org.scala-lang:scala-library", versions["scala3"]))
groups["build"].add(("org.scala-sbt:sbt", version))
coordinates = sorted(set.union(*groups.values()))
payload = {"queries": [{"package": {"ecosystem": "Maven", "name": name}, "version": v}
                       for name, v in coordinates]}
req = urllib.request.Request("https://api.osv.dev/v1/querybatch", json.dumps(payload).encode(),
                             {"Content-Type": "application/json"})
with urllib.request.urlopen(req, timeout=60) as response:
    results = dict(zip(coordinates, json.load(response)["results"], strict=True))

issues = False
for group, deps in groups.items():
    print(f"{group}: {len(deps)} coordinates")
    for key in sorted(deps):
        result = results[key]
        if result.get("vulns") or result.get("next_page_token"):
            issues = True
            print(*key, *(entry["id"] for entry in result.get("vulns", [])))
sys.exit(1 if issues else 0)
