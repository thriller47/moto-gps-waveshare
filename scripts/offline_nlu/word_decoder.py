"""Word-boundary constrained BIO decoding, using only original-text offsets."""
import re
import numpy as np

# Preserve apostrophes and internal hyphens, including Cortina d'Ampezzo,
# Saint-Vincent, un'ora. Punctuation outside words is independently scored.
_WORD = re.compile(r"[^\W_]+(?:['’\-][^\W_]+)*|[^\s]", re.UNICODE)


def decode_words(text, offsets, logits, bio):
    # Associate every real tokenizer piece with its original lexical unit.
    # A token spanning more than one lexical unit joins those units, so a
    # prediction can never split a tokenizer piece or the interior of a word.
    units = [(m.start(), m.end()) for m in _WORD.finditer(text)]
    groups = []
    for i, (s, e) in enumerate(offsets):
        if s == e:
            continue
        overlap = [(a, b) for a, b in units if a < e and b > s]
        if not overlap:
            continue
        start, end = overlap[0][0], overlap[-1][1]
        if groups and start < groups[-1][1]:
            groups[-1][1] = max(groups[-1][1], end)
            groups[-1][2].append(i)
        else:
            groups.append([start, end, [i]])
    if not groups:
        return []
    roles = [tag[2:] for tag in bio if tag.startswith("B-")]
    index = {tag: i for i, tag in enumerate(bio)}
    n = len(bio)
    # O scores every piece as O, B scores first piece B and rest I,
    # I scores every piece I. Average avoids over-weighting long wordpieces.
    emissions = np.empty((len(groups), n), dtype=np.float64)
    for k, (_, _, pieces) in enumerate(groups):
        scores = np.asarray(logits)[pieces]
        emissions[k, 0] = scores[:, 0].mean()
        for role in roles:
            b, i = index["B-"+role], index["I-"+role]
            emissions[k, b] = (scores[0, b] + scores[1:, i].sum()) / len(pieces)
            emissions[k, i] = scores[:, i].mean()
    # Viterbi: an I-role may follow B/I of the same role only.
    allowed = np.ones((n, n), dtype=bool)
    for role in roles:
        b, i = index["B-"+role], index["I-"+role]
        allowed[:, i] = False
        allowed[[b, i], i] = True
    prev = emissions[0].copy()
    for role in roles:
        prev[index["I-"+role]] = -np.inf
    back = []
    for row in emissions[1:]:
        options = np.where(allowed, prev[:, None], -np.inf)
        pointers = options.argmax(axis=0)
        prev = options[pointers, np.arange(n)] + row
        back.append(pointers)
    path = [int(prev.argmax())]
    for pointers in reversed(back):
        path.append(int(pointers[path[-1]]))
    path.reverse()
    spans = []
    active = None
    for (s, e, _), label in zip(groups, path):
        tag = bio[label]
        if tag == "O":
            active = None
            continue
        prefix, role = tag.split("-", 1)
        if prefix == "I" and active is not None and active["role"] == role:
            active["end"] = e
            active["text"] = text[active["start"]:e]
        else:
            active = dict(role=role, start=s, end=e, text=text[s:e])
            spans.append(active)
    return spans
