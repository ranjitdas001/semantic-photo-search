"""Offline input checks using whole words from the local CLIP tokenizer."""
from functools import lru_cache
import re
import string


TOO_SHORT = "Please enter at least 3 characters."
UNRECOGNIZED = "Please enter a meaningful search query."

# CLIP splits some valid names and photo terms into multiple tokens.
EXTRA_WORDS = frozenset("""
    kaziranga guwahati assam taj mahal whatsapp python pdf screenshot screenshots
    surfboard surfboards selfie selfies frisbee laptop dog cat snake sunset space
    object match elephant dimly astronaut invoice
""".split())
FILLERS = set("a an the in on at to of for and or with is are".split())
KEYBOARD_ROWS = ("qwertyuiop", "asdfghjkl", "zxcvbnm")


@lru_cache(maxsize=1)
def vocabulary(tokenizer):
    return EXTRA_WORDS.union(
        token[:-4] for token in tokenizer.get_vocab()
        if token.endswith("</w>") and token[:-4].isalpha()
    )


def recognized(word, words):
    if len(word) < 2 or word in FILLERS:
        return False
    if re.search(r"(.)\1{3,}", word) or len(set(word)) == 1:
        return False
    if word in {"asd", "qwe", "zxc"}:
        return False
    if len(word) >= 4 and any(word in row or word[::-1] in row
                              for row in (*KEYBOARD_ROWS, string.ascii_lowercase)):
        return False
    if word in words:
        return True
    # Allow one missing, extra, swapped or mistyped letter in longer words.
    if not 5 <= len(word) <= 24:
        return False
    for i in range(len(word) + 1):
        left, right = word[:i], word[i:]
        if left + right[1:] in words or left + right[:2][::-1] + right[2:] in words:
            return True
        for letter in string.ascii_lowercase:
            if left + letter + right in words or left + letter + right[1:] in words:
                return True
    return False


def query_error(query, tokenizer):
    text = query.strip().casefold()
    if len(text) < 3:
        return TOO_SHORT
    tokens = re.findall(r"[^\W\d_]+", text)
    if not tokens:
        return UNRECOGNIZED
    if sum(map(len, tokens)) < 3:
        return TOO_SHORT
    words = vocabulary(tokenizer)
    if not any(recognized(word, words) for word in tokens):
        return UNRECOGNIZED
    return None
