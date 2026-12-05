#!/usr/bin/env python3
"""Regenerate Android's answer text vectors from phone-service ``opos.ai_answers``.

Strings are UTF-16BE hex (surrogatepass) so lone surrogates survive; ``text_ok`` takes raw bytes.
"""

from __future__ import annotations

import argparse
import sys
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "phone-service" / "src"))
from opos import ai_answers as a  # noqa: E402

DEST = ROOT / "android/tests/fixtures/answer-text-vectors.tsv"

SENTENCES = (
    "",
    "A GPU is a specialized processor designed for parallel work. "
    "2. Rasterization: Converting those 3D vector shapes into a",
    "A GPU is a specialized processor. It has many cores.",
    "A hanging clause with no terminator",
    "A GPU has two steps. 2. Rasterization converts shapes into pixels.",
    "The card was released in 2025. It has more cores now.",
    "Hi. " + "word " * 30,
    "A thermal limit of at least 100\u00b0C is recommended.\n\nVII. Battery and",
    "The cable carries data.\n\nVII.",
    "The cable carries data.\n\n10. Check the",
    "The cable carries data.\n## 3.",
    "The cable carries data.\n- b.",
    "The cable carries data.\n\n3.1. Battery and",
    "The cable carries data.\n3. b. Check the",
    "The cable carries data.\n**IV**. Power",
    "The cable carries data.\n__3__. Heat",
    "The cable carries data.\n## IV. Heat",
    "A GPU has stages. Here are the steps:\nII. Battery and",
    "A GPU has stages. For example:\n- b. Memory and",
    "A GPU has stages. Overview:\n3.1. Battery and",
    "How does a GPU work?\n\nI. Parallel processing and",
    "Which option is fastest here?\nB. The second one and",
    "A GPU has stages. Here are the steps:\n10. Check the",
    "We computed it. Which option is fastest here?\nA.  ",
    "Intro.\nI. First item is done.\nII. Second item",
    "The cable carries data.\n**IV.** b. Power",
    "The cable carries data.\n\u2022 12. Heat",
    "The cable carries data. It worked in 2025.",
    "Did it resume? Yes.",
    "Which option is fastest here? A.",
    "The figure is shown in the guide. See Fig. 10.",
    "The model is rated for approx. 60.",
    "The answer was short. 100!",
    "The tool is called the CLI.",
    "The card was released in 2025. It has 16 GB.",
    "Which option is fastest here?\nA.",
    "We computed the value. The constant is:\n42.",
    # Whitespace beyond ASCII, as Python's \s and str.isspace() see it.
    "The cable carries data.\u00a0It is fast\u3000and",
    "The cable carries data.\u2028II. Battery and",
    "The cable carries data.\u3000\u3000",
    "One sentence ends here.\u2003Then a clause",
    "Done.\u0085",
    # Unicode digits in the one-digit-marker lookbehind.
    "The step count is \u0663. Then a clause that keeps going on",
    "The total is 4 \u0663. Then more words follow here",
    "Values: x 7. Then a short clause",
    # Closers, multiple terminators, and non-BMP text.
    "He said \u201cit works.\u201d Then",
    "Really?!) And then",
    "Is it done?\" Yes and",
    "The GPU \U0001f5a5 is ready. Then \U0001f972 a clause",
    "Caf\u00e9 \u6771\u4eac is open. \u6771\u4eac then",
    "x" * 70 + " short. " + "y" * 20,
    "Short. " + "\U0001f972" * 80,
    "Short. " + "\U0001f972" * 30,
    "Intro sentence here.\n" + "-" * 300 + " x.",
    "Intro sentence here.\n" + "#" * 300 + "Heading.",
    "Intro sentence here.\n" + "*_" * 150 + " Word." * 15,
    "Word. " * 50,
    "Ends with CRLF.\r\nNext line and",
    "The list has items 2.. then more words to keep going",
    "Step 2?! then the next clause keeps going on",
    "Value \U0001d7d9. unfinished",
    "Value \U0001e950. unfinished",
    "2. Starts with a digit marker and then ends.",
    "\t3. Tab marker line then words. And then",
    "X. " * 400,
)

TEXT_OK = (
    b"", b"plain", b"tab\tand\nnewline", b"carriage\r", b"nul\x00", b"bell\x07", b"del\x7f",
    "c1 \u0085".encode(), "c1 \u009f".encode(), "nbsp\u00a0".encode(), "\u200b zero width".encode(),
    "\U0001f972".encode(), "\u6771\u4eac".encode(),
    b"\xff", b"\xc0\xaf", b"\xe0\x80\xaf", b"\xed\xa0\x80", b"\xed\xbf\xbf", b"\xf4\x90\x80\x80",
    b"\xf0\x9f\xa5", b"\xc3", b"ok \xc3\xa9", b"\xef\xbb\xbfbom",
)

CLEAN = (
    "", "plain", "CRLF\r\nline", "nul\x00 bell\x07 del\x7f", "c1\u0085\u009f end", "keep\ttab\nnl",
    "lone \ud800 high", "lone \udfff low", "pair \U0001f972 ok", "nbsp\u00a0 zwsp\u200b",
    "\ud83e", "\udd72\ud83e",
)

REQUEST_IDS = (
    "0" * 32, "0123456789abcdef" * 2, "0123456789ABCDEF" * 2, "0" * 31, "0" * 33, "g" * 32,
    "", "0123456789abcdef0123456789abcde\u0661", "0" * 32 + "\n",
)


def digit_ranges() -> list[tuple[int, int]]:
    """Python's ``\\d`` set (category Nd) as inclusive ranges; Java pins the same table."""
    ranges: list[tuple[int, int]] = []
    start = None
    for cp in range(0x110001):
        digit = cp <= 0x10FFFF and unicodedata.category(chr(cp)) == "Nd"
        if digit and start is None:
            start = cp
        elif not digit and start is not None:
            ranges.append((start, cp - 1))
            start = None
    return ranges


def digit_sentences() -> list[str]:
    """One-digit markers with the first and last digit of every range, BMP and supplementary."""
    out = []
    for first, last in digit_ranges():
        for cp in (first, last):
            out.append(f"Value {chr(cp)}. unfinished clause")
            out.append(f"Value x{chr(cp)}. unfinished clause")
    return out


def u16(text: str) -> str:
    return text.encode("utf-16-be", errors="surrogatepass").hex()


def rows() -> list[str]:
    out = ["# op\tinput\t->\toutput; strings are UTF-16BE hex, text_ok input is raw bytes hex"]
    out += [f"text_ok\t{data.hex()}\t->\t{str(a.text_ok(data)).lower()}" for data in TEXT_OK]
    out += [f"clean\t{u16(text)}\t->\t{u16(a.clean(text))}" for text in CLEAN]
    out += [f"valid_request_id\t{u16(value)}\t->\t{str(a.valid_request_id(value)).lower()}"
            for value in REQUEST_IDS]
    out += [f"complete_sentences\t{u16(text)}\t->\t{u16(a.complete_sentences(text))}"
            for text in (*SENTENCES, *digit_sentences())]
    out.append("digit_ranges\t-\t->\t" + ",".join(f"{first:x}-{last:x}" for first, last in digit_ranges()))
    out.append(f"constant\tMAX_QUESTION_BYTES\t->\t{a.MAX_QUESTION_BYTES}")
    out.append(f"constant\tMAX_ANSWER_BYTES\t->\t{a.MAX_ANSWER_BYTES}")
    return out


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEST)
    args = parser.parse_args()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text("\n".join(rows()) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
