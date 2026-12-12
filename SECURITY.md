# Security Policy

## Supported Versions

Only the latest published release is supported. Fixes are not back-ported to earlier major or minor
versions; upgrade to the current release to pick them up.

## Reporting a Vulnerability

Please **do not** open a public GitHub issue for security vulnerabilities.

Instead, use [GitHub Security Advisories](https://github.com/sendline-now/metrics4s/security/advisories/new)
to report privately, or email **shadowsmind.dev@gmail.com** with details and, if possible, a minimal
reproduction.

You should expect an acknowledgement within a few days. Once a fix is available, we'll coordinate on
disclosure timing and credit before making anything public.

## Operating the exporter

Bind the example exporter to loopback. For a remote collector, choose a private interface and restrict access to
the scrape endpoint. The overload without a host can listen on all interfaces. Avoid personal data, request
identifiers and untrusted strings in labels or help text. Use closed domains and set series budgets before serving
traffic. Time-bound remote callbacks or export a periodically refreshed snapshot.

## Dependency checks

CI submits public Maven names and versions from the resolved application, test and build classpaths to OSV.
A match fails that check. The image jobs report high and critical package findings separately for each integration
image. Treat those reports as inputs to review. They do not establish reachability, cover the build host or check
a downstream deployment. Keep test containers isolated and free of production credentials.
