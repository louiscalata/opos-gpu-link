# Summary mode design

This note describes **Summary**, a notes-to-readable-page mode for the Surface Duo reader.

Summary has two writing modes that are a user setting:

- **Tidy**: clean and organize the note, and keep every fact, including names, dates, numbers, and uncertainty.
- **Shorten**: make an explicit shorter synopsis that keeps the load-bearing facts and invents nothing.

Summary also has an output shape setting that is independent from the writing mode:

- **Prose**
- **Structured**

If the writing mode is unset, the user has not chosen yet. The first run shows both choices and does not auto-run.

## Inputs for the first ship

Supported inputs:

- pasted text
- Android share-in of `text/plain`, with no URL fetch
- local `.txt` or `.md` files through the Storage Access Framework
- UTF-8 text

Rejected inputs:

- empty input
- binary content
- cloud sign-in

## Context budget

The on-device context budget starts at:

- **2,048 tokens total**
- **1,200 to 1,500 tokens of source**

Long notes are split into ordered chunks and stitched back together. The source is never truncated.

## Result record

The result record stores:

- `text`
- `mode`
- `shape`
- `origin`
- `source`

`origin` uses these labels:

- **On device**
- **Improved on PC**
- **Rules-only**

## Post-processing

Post-processing removes:

- a chatbot preamble
- a wrapping code fence

## Layout in spanned posture

In spanned posture, the source note is shown in the left pane and the rewritten page is shown in the right pane.

## Implementation notes

The request model, chunker, and post-processor are separate small pure classes.

## Open questions

- Product default mode
- On-device model
- Ink input
