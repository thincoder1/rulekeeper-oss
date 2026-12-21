# Security

RuleKeeper reads and runs code from the projects it is pointed at, so security reports are welcome.

## Reporting a vulnerability

Please do not open a public issue. Use GitHub's private reporting instead: on this repository's **Security** tab,
choose **Report a vulnerability**. Only the maintainer sees the report.

Include what you ran, what happened, and what you expected. You will get an answer within a week.

## What is in scope

- The scanner classifying code as a pure calculation when it has side effects, so that RuleKeeper runs it.
  Never running such code is a core promise (see [the benchmark](docs/benchmark/README.md) for one case that was found and fixed).
- The review screen (`review`): it is meant to listen on 127.0.0.1 only and to refuse forged or stale forms.
- Signed evidence: any way to change `evidence.json` or the files it fingerprints and still pass `verify-evidence`.
- Anything that sends code anywhere other than the AI endpoint the user chose.

## Supported versions

Only the latest commit on `main` is supported while RuleKeeper is at version 0.x.
