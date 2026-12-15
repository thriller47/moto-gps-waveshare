"""Raw V9 evaluation: known-label exact match, macro intent and safety diagnostics.
No runtime execution policy, confidence calibration or legacy label projection.
"""
from collections import Counter

NON_EXECUTABLE = {'NO_ACTION', 'REJECT'}


def decode_bio(text, offsets, labels):
    if len(offsets) != len(labels):
        raise ValueError('Offset/label length mismatch')
    spans, issues = [], []
    active = None
    for (a, b), label in zip(offsets, labels):
        if not 0 <= a <= b <= len(text):
            raise ValueError('Invalid token offset')
        if a == b:
            active = None
            continue
        if label == 'O':
            active = None
            continue
        prefix, sep, role = label.partition('-')
        if not sep or prefix not in ('B', 'I') or not role:
            raise ValueError('Invalid BIO label: '+label)
        if prefix == 'I' and active is not None and active['role'] == role and a >= active['end']:
            active['end'] = b
            active['text'] = text[active['start']:b]
            continue
        if prefix == 'I':
            issues.append('orphan_or_mismatched_I')
        active = dict(role=role, start=a, end=b, text=text[a:b])
        spans.append(active)
    return spans, issues


def span_set(entities):
    return {(e['role'], e['start'], e['end']) for e in entities}


def f1(c):
    d = 2*c['tp']+c['fp']+c['fn']
    return 2*c['tp']/d if d else None


def tally(c, gold, pred):
    c['tp'] += len(gold & pred)
    c['fp'] += len(pred-gold)
    c['fn'] += len(gold-pred)


def metrics(rows, predictions, intents):
    if not rows or len(rows) != len(predictions):
        raise ValueError('Expected aligned, nonempty gold and predictions')
    classes = {i: Counter() for i in intents}
    confusion = {i: Counter() for i in intents}
    spans, prefs = Counter(), Counter()
    count = Counter()
    errors = []
    for row, pred in zip(rows, predictions):
        if row['id'] != pred['id']:
            raise ValueError('Prediction ID/order mismatch')
        g, p = row['intent'], pred['intent']
        if g not in classes or p not in classes:
            raise ValueError('Unknown intent')
        confusion[g][p] += 1
        classes[g]['support'] += 1
        classes[p]['predicted'] += 1
        correct = g == p
        classes[g]['correct'] += int(correct)
        count['intent_correct'] += int(correct)
        if g in NON_EXECUTABLE:
            count['non_executable'] += 1
            count['false_executable_intent'] += int(p not in NON_EXECUTABLE)
            count['raw_spans_on_non_executable'] += int(bool(pred['entities']))
        entity_ok = True
        if row['entity_supervised']:
            count['entity_rows'] += 1
            gold, predicted = span_set(row['entities']), span_set(pred['entities'])
            tally(spans, gold, predicted)
            entity_ok = gold == predicted and not pred.get('bio_issues')
            count['entity_exact'] += int(entity_ok)
        known = set(row['preference_known'])
        gold_pref = set(row['preferences'] or [])
        if not gold_pref <= known:
            raise ValueError('Invalid gold preference mask')
        pref_ok = True
        if known:
            count['preference_rows'] += 1
            count['known_preference_labels'] += len(known)
            predicted = set(pred['preferences']) & known
            tally(prefs, gold_pref, predicted)
            pref_ok = gold_pref == predicted
            count['preference_exact'] += int(pref_ok)
        count['bio_issue_rows'] += int(bool(pred.get('bio_issues')))
        full = correct and entity_ok and pref_ok
        classes[g]['full_exact'] += int(full)
        count['known_full_exact'] += int(full)
        if not full:
            errors.append(dict(id=row['id'], text=row['text'], gold_intent=g,
                               predicted=pred, intent_ok=correct, entity_ok=entity_ok,
                               preference_ok=pref_ok))
    per_intent = {}
    for i,c in classes.items():
        tp = c['correct']
        c_f1 = 2*tp/(c['support']+c['predicted']) if c['support']+c['predicted'] else None
        per_intent[i] = dict(support=c['support'], predicted=c['predicted'], correct=tp,
                             f1=c_f1, full_exact=c['full_exact']/c['support'] if c['support'] else None)
    supported = [m for m in per_intent.values() if m['support']]
    return dict(count=len(rows), intent_accuracy=count['intent_correct']/len(rows),
                intent_macro_f1=sum(m['f1'] for m in supported)/len(supported),
                known_full_exact=count['known_full_exact']/len(rows),
                macro_known_full_exact=sum(m['full_exact'] for m in supported)/len(supported),
                span_f1=f1(spans), span_counts=dict(spans), preference_micro_f1=f1(prefs),
                preference_counts=dict(prefs), counters=dict(count), per_intent=per_intent,
                confusion={i:dict(c) for i,c in confusion.items()}, errors=errors)
