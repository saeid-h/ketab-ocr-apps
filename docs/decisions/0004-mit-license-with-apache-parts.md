# 0004 – MIT for our code, Apache-2.0 kept for Ketab OCR's parts

Status: accepted, 2026-12-09

## Context

The owner wants the most permissive licence that respects Ketab OCR's licence (Apache-2.0, code and models) and a
clear thank-you to its author.

## Decision

Code written here is MIT. Ketab OCR's parts keep Apache-2.0: the submodule, the bundled models, the upstream sample
images and the files ported from its Python code (each with an SPDX header naming its source and saying it was
modified). `NOTICE` lists them; `LICENSES/Apache-2.0.txt` holds the text; apps ship both and list third-party
licences on their About screen. The credit to Ketab OCR and its author appears in the README, `docs/credits.md`,
every About screen, every manual and every release note; `CITATION.cff` points to Ketab OCR.

## Consequences

- Anyone may reuse the apps' code under MIT; reusing the ported pipeline or the models follows Apache-2.0.
