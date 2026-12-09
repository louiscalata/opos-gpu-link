# Follow-up questions

Status: development build only; not on main and not in a published release.

## What it does

A "Follow up" button sits next to "Save to Notes" on a full answer in the reader, and next to "Refresh" in the History detail. Tapping it opens the "Ask the models" composer, scoped by default to "This chain". Earlier turns are packed into the question text when Send is tapped in that composer. Plain Send, without Follow up, is unchanged: its request body is compared byte-for-byte with the request body of the build before this feature in a test.

Models keep no chat history of their own. That is why earlier turns are sent inside the question.

## Context sources

Three sources are offered in the composer.

| Source | What it collects | Order and extent |
| --- | --- | --- |
| This chain | Saved questions reached from the selected saved question by following parent links | At most 8 questions, including the selected one |
| Recent History | Saved questions | Newest first |
| Notebook: `<title>` | Saved questions tagged with that notebook, plus its notes | Newest first |

One completed answer is used per question: the selected pane's answer, else the first finished pane. If the selected pane holds an unfinished or guarded answer, that question is skipped.

History records now store the notebook and parent question IDs. Older History records are still read.

## How context is packed

Context is packed into the question text. The wire layout is:

```
Earlier in this conversation:
Q: <earlier typed question>
A: <answer excerpt>

Note: <note excerpt>

Question:
<new typed question>
```

Entries are separated by a blank line. `Note:` entries appear only for the notebook source.

The combined limit is 4,096 UTF-8 bytes. The typed question is kept whole. Excerpts end at code-point boundaries. If no context fits, the typed question is sent alone. If the typed question alone is over 4,096 bytes, it is sent as a plain question without context.

## Limits

- Combined packed size: 4,096 UTF-8 bytes.
- Chain depth: at most 8 questions, including the selected one.
- One completed answer per question.

## Anti-loop notes

"Asked earlier in this thread" is shown as a short notice after a follow-up is sent when its text, lower-cased with whitespace collapsed, equals a question already in the chain. The send is not blocked. The matching earlier turn is left out of the packed context.

"Same as the previous answer" is shown on a finished follow-up answer when it matches the parent question's answer in the same pane. Both answers must be at least 200 characters after normalising, and must be identical or share at least 90% of their 5-word sequences, measured as set overlap. The note is not shown when the answer is flagged as garbled. The note does not hide the answer. A manual Retry is offered.

Repeat detection for answer text flags consecutive cycles of long sentences or lines at the end of an answer. A manual Retry is offered. There is no automatic Retry that replaces the answer.

## Verification status

Verified on phones, Fold only, on installed build 741ed187:

- On 8 Dec 2026, "Follow up" was shown next to "Save to Notes".
- Tapping it opened the composer with "This chain".
- The composer was closed without sending.

Not exercised on a phone:

- A real follow-up send.
- The button on the Flip.
- The anti-loop notes triggering.

Host tests are not phone tests. 183 host test classes pass offline for the Follow up button and context packing, and 184 with the anti-loop notes. A compile-only Android build passes. These are build-time checks.
