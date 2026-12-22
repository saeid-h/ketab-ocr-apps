# 0012 – One design for all apps: open, read, check, export

Status: accepted, 2026-12-21.

## Context

Until 0.2 each app had a Read tab and a Books tab, two tools with two workflows. Lines the reader was not sure of had a red
outline, which was easy to miss, and in a converted book nothing showed them at all: the files were written as soon as the
last page was read. A mistake was found later, in Word, far from the page it came from.

Three designs were drawn: a library of documents first, a result as fast as possible, and proofreading at the centre.

## Decision

- Proofreading at the centre. Every app has the same four steps, for a photo and for a whole book: **Open, Read, Check,
  Export**. No tabs; Settings holds language, theme, updates, models, help and licences.
- **Check** shows one unsure line at a time (confidence below 0.85), its print above its text: keep it, correct it, or skip.
  Any other line can be picked on the page and corrected.
- Yellow means "to be checked" and nothing else.
- A book is read first and its files are made afterwards, from the saved pages and the corrections. Any format can be made
  later without reading again. Pages can be checked while the rest is read.
- Images read are kept as documents (on by default, can be turned off), so work can be left and taken up again.
- The words, colours and the order of things are the same in every app; what differs is what the platform does (share sheet,
  drag and drop, keyboard, notifications).

## Consequences

- Saved pages hold each line's confidence, and the corrections beside it. The Python app keeps them in a `.check` file next to
  the package's own page file, which stays as ketab-ocr writes it. Books converted by 0.2 still open.
- The apps keep more on the device than before: images and pages, until the user deletes them.
- Confidence is not truth: on worn print the reader misreads some lines with a high confidence, and Check does not stop at
  those. The manuals say so. Lowering the bar would show many right lines and make people stop reading them.
- The macOS and iOS apps now share their views as well as their pipeline.
