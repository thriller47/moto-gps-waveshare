"""Maximum-score legal BIO path, without learned transitions or intent hints."""
import math


def viterbi(logits, offsets, labels):
    if len(logits) != len(offsets) or not labels or labels[0] != 'O' or len(set(labels)) != len(labels):
        raise ValueError('Invalid BIO inputs')
    lookup = {s:i for i,s in enumerate(labels)}
    predecessors = {}
    for i, label in enumerate(labels):
        if label == 'O' or label.startswith('B-') and len(label)>2:
            continue
        if not label.startswith('I-') or 'B-'+label[2:] not in lookup:
            raise ValueError('Invalid BIO vocabulary')
        predecessors[i] = (lookup['B-'+label[2:]],i)
    scores = [0.] + [-math.inf]*(len(labels)-1)
    back = []
    previous_end = None
    for row,(a,b) in zip(logits,offsets):
        if len(row)!=len(labels) or not all(math.isfinite(x) for x in row) or not 0<=a<=b:
            raise ValueError('Invalid logits or offsets')
        best = max(range(len(labels)),key=scores.__getitem__)
        nxt = [-math.inf]*len(labels)
        parents = [best]*len(labels)
        for j in (range(len(labels)) if a<b else (0,)):
            if j in predecessors:
                if previous_end is None or a<previous_end:
                    continue
                parent = max(predecessors[j],key=scores.__getitem__)
            else:
                parent = best
            nxt[j] = scores[parent]+row[j]
            parents[j] = parent
        scores = nxt
        back.append(parents)
        previous_end = b if a<b else None
    state = max(range(len(labels)),key=scores.__getitem__)
    path = []
    for parents in reversed(back):
        path.append(labels[state])
        state = parents[state]
    return path[::-1]
