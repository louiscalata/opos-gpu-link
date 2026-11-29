# Notes Rewrite design

Status: proposed. Nothing in this note is built on this branch. Where the note refers to existing code, it names the class or file; everything else is a proposal to review.

Notes Rewrite turns a rough note into a readable page. It runs on the OPOS launcher app (`os.opos.launcher`). The Surface Duo matters only for the two-pane layout described under [Layout](#layout).

## Name

The branch and file name use the earlier working name, "Summary mode". That name is already taken. The app has a Summary feature that compares the model answers to one question. Its parts are `NewspaperSummary`, `SummaryPaintPolicy`, the `summary_*` strings in `android/app/src/main/res/values/strings.xml` (`summary_title` "Summary", `summary_empty` "Ask the models to compare their answers."), the pinned Summary bar in `NotesSheet`, and the `summaryCard`, `summaryDialog` and `summaryExpanded` state in `MainActivity`.

This feature is called **Rewrite** in the UI ("Rewrite note"). It is unrelated to the answer Summary and shares no code or state with it. New code uses the `Rewrite` class prefix and the `rewrite_` string prefix, never `Summary` or `summary_`.

The sibling branch `duo/summary-postprocess` (PR #211) adds `SummaryPostProcess`. That class should be renamed `RewritePostProcess` before it merges.

## Modes and shapes

The user picks a writing mode and an output shape. They are independent settings.

Writing modes:

- Tidy fixes spelling, grammar and order, and keeps every fact. Names, dates, numbers, links and stated uncertainty ("maybe", "TBD", a question mark) all stay. The output is about as long as the source.
- Shorten writes a shorter version. It keeps the names, dates, numbers and decisions it needs, and adds nothing that is not in the source. Its output is meant to be at most about 40% of the source length.

Output shapes:

- Prose is plain paragraphs, with no headings and no list markers.
- Structured uses `##` headings and `-` bullet lists. `AnswerMarkdownParser` already renders both.

### First run

The writing mode has no default. Until the user picks one, Rewrite shows the two mode choices with neither selected, and the Run button stays disabled. The shape choice is on the same screen, with Prose preselected. Both choices are saved and reused on later runs, and both can be changed before any run.

## Inputs

Input sources:

- text pasted into the Rewrite box
- the current Notes sheet text (stored under the `local_newspaper_notes` preference in `MainActivity`)
- Android share-in of `text/plain` (`ACTION_SEND`). The manifest has no such intent filter yet.
- a `.txt` or `.md` file opened through the Storage Access Framework (`ACTION_OPEN_DOCUMENT` with `text/plain` and `text/markdown`). The app uses SAF nowhere yet.

The app never fetches a URL and adds no account sign-in. A SAF provider is read only through the stream it returns.

### Decoding

File and share bytes are decoded in this order:

1. A UTF-8 byte order mark (BOM) is removed, and the rest is decoded as UTF-8.
2. A UTF-16 LE or BE BOM selects UTF-16, and the BOM is removed.
3. Anything else is decoded as strict UTF-8. Invalid byte sequences cause rejection; nothing is replaced with U+FFFD.

Line endings are normalized to `\n` after decoding.

### Rejections

Each rejection is a `RewriteRejection` value with its own message. No model runs on a rejected input.

| Value | Condition |
| --- | --- |
| `EMPTY` | Zero characters after decoding. |
| `BLANK` | Only whitespace. |
| `NOT_TEXT` | Any U+0000, or more than 1% of characters are C0 controls other than tab, newline, carriage return and form feed. |
| `BAD_ENCODING` | Strict UTF-8 or UTF-16 decoding failed. |
| `LINK_ONLY` | After trimming, the text is a single `http://` or `https://` token. The message asks the user to share the text itself. |
| `TOO_LARGE` | More than 20,000 characters after decoding, or a file over 256 KiB. The file reader stops at 256 KiB plus one byte and does not read the rest. |

| `TOO_MANY_CALLS` | The run would need more model calls than the cap in [Chunking](#chunking). |

There is no partial run on oversized input. The message states the 20,000-character limit.

## Budget

The phone model is not chosen yet (see [Open questions](#open-questions)), so budgets are in characters, not tokens. The design assumes a 2,048-token context and 3 characters per token. That ratio is lower than the usual English figure of about 4 and leaves a margin. A further 10% is held back, which gives 5,529 usable characters per call.

| | Tidy | Shorten |
| --- | --- | --- |
| Instructions | 600 | 600 |
| Source per chunk | 2,200 | 3,400 |
| Output reserve | 2,700 | 1,500 |
| Generation cap (`max_tokens`) | 900 | 500 |

Tidy gets a smaller source share because its output is about the size of its input. The generation cap is the output reserve divided by 3.

Once a model is chosen, these constants are re-derived from that model's context size and tokenizer. Token counts are measured on a fixed test corpus of notes, and the per-character ratio is replaced with the measured one.

## Chunking

`RewriteChunker` splits the source into ordered chunks of at most the mode's source size.

- It cuts at a paragraph break (a blank line) when one falls within the limit.
- Otherwise it cuts after the last sentence end before the limit. A sentence end is `.`, `?` or `!` followed by whitespace, or a line break.
- Otherwise it cuts at the last whitespace before the limit.
- With no whitespace, it cuts at the limit, never between the two halves of a surrogate pair.
- A fenced code block that fits in one chunk is never split.
- Chunks do not overlap. Overlap would duplicate facts in Tidy output.

A run that needs more than 16 model calls in total is rejected before it starts (`TOO_MANY_CALLS`). At the 20,000-character limit, Tidy needs about 10 calls. Shorten needs about 12: 6 first-pass calls, then 3, 2 and 1 merge calls if each output is 40% of its source.

### Stitching

- Tidy, Prose: chunk outputs are joined with one blank line between them. This holds up because Tidy keeps all content.
- Tidy, Structured: each chunk's request includes the last heading of the previous chunk's output, so the model can continue under it. When joining, a chunk's first heading is dropped if it matches the previous chunk's last heading, ignoring case and surrounding whitespace.
- Shorten: with one chunk, its output is the result. With more than one, the first pass shortens each chunk. The joined first-pass outputs then become the source of a final Shorten pass in the requested shape. If that joined text is longer than one Shorten chunk, it is chunked and shortened again. A run fails (`TOO_MANY_CALLS`) after 4 levels or 16 calls in total.

## Backends and origin

All chunks of one run go to the same backend. If the backend fails partway through, the run fails and keeps no partial text, so one result never mixes origins.

- Phone model: the request goes to the phone's local model service (`AiClient`, `127.0.0.1:8765`). This is the default.
- Computer model: the user taps "Run on Mac", "Run on PC" and so on, worded by `ComputerWords`. The request goes over the existing paired USB link. This is a full rerun on the computer that replaces the current result. It does not edit the phone's output. It is offered only when a computer is paired and connected.
- Rules only: offered when no model is reachable, and for Tidy only. Rules-only Tidy trims trailing spaces, turns three or more blank lines into one, rewrites `*`, `+` and `•` bullets as `- `, and in Prose joins wrapped lines inside a paragraph. It changes no words. Shorten without a model shows "Shorten needs a model" and does not run.

## Result record

`RewriteResult` is immutable. It has these fields:

| Field | Type | Meaning |
| --- | --- | --- |
| `text` | `String` | Cleaned, stitched output. Empty if the run failed. |
| `mode` | `RewriteMode` | `TIDY` or `SHORTEN` |
| `shape` | `RewriteShape` | `PROSE` or `STRUCTURED` |
| `origin` | `RewriteOrigin` | `PHONE_MODEL`, `COMPUTER_MODEL` or `RULES_ONLY` |
| `modelId` | `String` or null | The model that ran. Null for `RULES_ONLY`. |
| `sourceKind` | `RewriteSourceKind` | `PASTE`, `NOTES`, `SHARE` or `FILE` |
| `sourceName` | `String` or null | File display name, for `FILE` only |
| `sourceText` | `String` | The decoded input. It drives the source pane and the fact check. |
| `chunkCount` | `int` | Number of first-pass chunks |
| `missingFacts` | `List<String>` | See [Fact check](#fact-check) |
| `addedFacts` | `List<String>` | See [Fact check](#fact-check) |
| `status` | `RewriteStatus` | `DONE`, `FAILED` or `CANCELLED` |
| `error` | `String` or null | A short reason when not `DONE` |
| `createdAtMillis` | `long` | Wall-clock time of the run |

The UI labels for `origin` are "On phone", "On Mac" or "On PC" (from `ComputerWords`), and "Rules only".

### Storage and privacy

- Only the most recent record is kept, in app-private storage. It is replaced by the next run and deleted by a Clear action. The manifest already sets `allowBackup="false"`.
- Rewrite records are not added to `HistoryStore`.
- Source text goes only to the phone's local model service, or to the paired computer after an explicit "Run on …" tap. It never goes to a cloud service.
- Notes can be private. Whether the companion writes request bodies to its logs has not been checked yet (see [Open questions](#open-questions)).

## Post-processing

`RewritePostProcess.clean(raw, sourceChunk)` runs on each model output before stitching. It removes two things:

1. A wrapping code fence. The first line starts with three backticks, the last line is exactly three backticks, and those two lines are removed. This is skipped when `sourceChunk` itself starts with a fence line, so a note that is a code block keeps its fence.
2. Up to two preamble lines at the start, skipping blank lines. A line counts as a preamble only if all of these hold:
   - It contains no digit.
   - It starts with "here is", "here's", "here are", "sure", "certainly", "of course", "okay" or "ok,", ignoring case.
   - It either ends with `:`, or is under 80 characters and contains "summary", "rewrite", "version" or "tidied".
   - The same line, trimmed and ignoring case, does not appear in `sourceChunk`.

The rest of the output is not changed.

The sibling branch's `SummaryPostProcess.clean(raw)` already applies the fence rule and the first three preamble conditions. To match this design it needs the `sourceChunk` argument, the two source checks and the rename.

## Fact check

`RewriteFactCheck` compares `sourceText` with `text` after stitching. It is a heuristic and does not prove anything. It flags problems but never blocks a result.

Fact tokens are:

- numbers, including decimals, separators, and the digits in dates and times
- URLs and email addresses
- capitalized words that do not start a sentence, which stand in for names
- for Tidy only, the hedge words "maybe", "perhaps", "probably", "possibly", "might", "unsure" and "TBD", plus `?`

The check produces two lists:

- `missingFacts` (Tidy only) lists source tokens that are not in the output.
- `addedFacts` (both modes) lists output tokens that are not in the source.

Comparison ignores case for words and is exact for numbers. When either list is not empty, the result shows "Check against your note" with the tokens listed, and offers the source pane.

## Layout

In this section, "spanned" means `SpanPolicy.resolve` returns `SIDE_BY_SIDE`. That happens only for a vertical hinge with at least 320 dp on each side.

Current state on this branch:

- `SpanLayoutController` keeps the page on the left screen and puts `SpanStatsView` on the right.
- `SpanPaneAssignment.Section` has only `MASTHEAD`, `ANSWERS`, `COMPOSER`, `STATS`, `HEAT` and `WORKING`.
- Nothing places a source note or a rewrite in a pane.

Proposal:

- Spanned: add `REWRITE_SOURCE` (left) and `REWRITE_RESULT` (right) to `SpanPaneAssignment.Section`. While Rewrite is open, the right pane shows the result instead of `SpanStatsView`. This needs `SpanLayoutController` to swap its right-pane view. The stats view comes back when Rewrite closes.
- Not spanned, including a horizontal hinge (`SpanPolicy` returns `NONE`): one pane shows the result, with a Source and Result toggle at the top.

## Pure classes and contracts

These classes have no Android dependencies, so they can be host-tested like the existing `Span*` and `Summary*` tests in `android/tests`.

- `RewriteInput.decode(byte[] bytes, int maxBytes)` and `RewriteInput.fromText(String text)` return either the normalized text or a `RewriteRejection`. They never throw on bad input.
- `RewriteRequest` holds the source text, mode, shape and backend. It is built only from accepted input, and carries the budget constants for its mode.
- `RewriteChunker.split(String text, int maxChars)` returns a `List<String>` and follows the rules in [Chunking](#chunking). Invariants:
  - No chunk is empty.
  - Every chunk is at most `maxChars` long.
  - Joining the chunks with no separator gives back exactly the input.
  - The `maxChars` argument must be positive; otherwise the method throws `IllegalArgumentException`.
- `RewritePrompt.build(RewriteRequest, String chunk, String previousHeading)` returns the instruction and source text. Its length is at most the instruction budget plus the chunk.
- `RewritePostProcess.clean(String raw, String sourceChunk)` follows [Post-processing](#post-processing). A null `raw` returns `""`.
- `RewriteStitcher.join(RewriteMode, RewriteShape, List<String> outputs)` follows [Stitching](#stitching). An empty list returns `""`.
- `RewriteFactCheck.check(RewriteMode, String source, String output)` returns `missingFacts` and `addedFacts`, following [Fact check](#fact-check).

## Test plan

Host tests to add with each class:

- Input
  - empty input gives `EMPTY`, and whitespace-only input gives `BLANK`
  - the UTF-8 BOM is removed
  - UTF-16 LE and BE input with a BOM decodes
  - an invalid UTF-8 sequence gives `BAD_ENCODING`
  - a NUL byte gives `NOT_TEXT`
  - a bare URL gives `LINK_ONLY`
  - text at 20,000 characters is accepted, and at 20,001 it gives `TOO_LARGE`
  - `\r\n` becomes `\n`
- Chunker
  - the join invariant holds over a corpus of notes
  - the limit falls inside a sentence, and the cut moves back to the sentence end
  - a single paragraph is longer than the limit
  - a single word is longer than the limit
  - the cut position lands on a surrogate pair
  - a fenced block that fits is not split
  - input shorter than the limit gives one chunk
- Post-processor
  - a wrapped fence is removed
  - a source note that is itself a fenced block keeps its fence
  - "Here is the tidied version:" is removed
  - "Here are the 3 actions:" is kept, because it has a digit
  - a preamble-like line that also appears in the source is kept
  - a third preamble line is kept
- Stitcher
  - a repeated Structured heading at a chunk boundary is dropped once
  - Tidy Prose joins with one blank line
  - Shorten with one chunk has no merge pass
- Fact check
  - a dropped date and a dropped name are reported in Tidy
  - an added number is reported in Shorten
  - a dropped "maybe" is reported in Tidy only
- Budget
  - for each mode, the instruction, source and output reserve together fit in 5,529 characters
  - the 16-call cap rejects a plan that is too large

## Open questions

1. Phone model. The candidates are the phone models already in the app, listed in the README: Nemotron Mini 4B, Qwen3.5-2B and Granite 4.1 3B. LFM2 is the comparison baseline. The choice needs each model's context size, tokenizer ratio on the notes corpus, and speed on the target phones. It blocks the final budget constants, the generation caps and the `max_tokens` values.
2. Companion logging. Check whether `companion/` writes request bodies to disk or stdout before "Run on …" ships. If it does, either turn that off for Rewrite requests or say so in the privacy copy. This blocks the computer backend.
3. Stats pane access. While Rewrite is open and spanned, the stats pane is hidden. The options are to accept that, or to add a toggle in the right pane. This blocks only the `SpanLayoutController` change.
4. Ink input. The options are to leave it out of the first ship (stylus handwriting through the system keyboard already produces text in the Rewrite box), or to add ink capture with on-device recognition. It blocks nothing in the first ship.
5. PR #211 alignment. Rename `SummaryPostProcess` to `RewritePostProcess`, and add the `sourceChunk` argument and source checks. This blocks merging PR #211 against this design.
