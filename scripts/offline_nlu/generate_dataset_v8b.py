#!/usr/bin/env python3
"""V8b contextual corpus. Preserve V8a benchmarks; add contrastive training and new suites."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import random
import re
import unicodedata
import generate_dataset_v8 as a

ACTIONS, BIO, ROLES, SERVICES = a.ACTIONS, a.BIO, a.ROLES, a.SERVICES
SEED = 4802
BASELINE_SHA = "a67036cdc7862a7b9957e76f1e2e5c6b948b36e169ff399ddfc510440680a7ee"
TRAIN = dict.fromkeys(SERVICES, 350) | dict(ADD_PLACE=200, REPLACE_DESTINATION=500,
    REMOVE_STOP=500, REMOVE_NEXT=150, MOVE_UP=350, MOVE_DOWN=350, REJECT=1200)
SUITE = a.QUOTAS["validation"].copy()
QUOTAS = {"train": TRAIN, "validation": SUITE, "blind": SUITE,
          "v8a_validation": a.QUOTAS["validation"], "heldout": a.QUOTAS["heldout"]}
PLACES = {
    "train": a.PLACES + ["Ora", "Sesto", "Prima Porta", "Finale Ligure", "Meta",
        "Ponte", "Fermo", "Sole", "Trento", "Via Po 8 a Torino", "Piazza del Popolo a Roma",
        "San Giovanni in Persiceto", "Colle del Nivolet", "Passo del Tonale"],
    "validation": ["Bolzano", "Bressanone", "Dobbiaco", "Feltre", "Agordo", "Levico Terme",
        "Riva del Garda", "Passo Rolle", "Via Mazzini 7 a Verona", "Piazza Duomo a Milano",
        "Castelrotto", "San Candido", "Merano", "Vipiteno", "Rovereto", "Arco",
        "Lavarone", "Moena", "Predazzo", "Tesero", "Canazei", "Fiera di Primiero",
        "Belluno", "Longarone", "Alleghe", "Arabba", "Corvara", "Selva di Val Gardena"],
    "blind": ["Pontremoli", "Sassello", "Bobbio", "Chiavari", "Sestri Levante", "Varazze",
        "Acqui Terme", "Ovada", "Novi Ligure", "Tortona", "Lerici", "Sarzana", "Ameglia",
        "Pietrasanta", "Camaiore", "Barga", "Castelnuovo di Garfagnana", "Abetone",
        "Pavullo nel Frignano", "Via Emilia 19 a Modena", "Piazza Grande a Gubbio",
        "Passo della Cisa", "Passo del Bracco", "Brugnato", "Varese Ligure", "Compiano",
        "Bedonia", "Borgo Val di Taro"]
}
FORMS = {
    "train": {
        "REPLACE_DESTINATION": [
            "Da questo momento la meta è {P}", "Ora voglio arrivare a {P}",
            "D'ora in avanti considera {P} come destinazione", "Adesso l'arrivo sarà {P}",
            "Non andiamo più a {Q}, puntiamo a {P}", "Lascia perdere {Q} come arrivo e scegli {P}",
            "La meta precedente non va bene, finiamo a {P}", "Invece di {Q} termina il giro a {P}",
            "Smetti di dirigerti a {Q} e imposta {P} come meta", "Cambia solo l'arrivo in {P}",
            "La destinazione finale diventa {P}", "Da adesso guida verso {P} come arrivo",
            "Al posto della destinazione attuale voglio {P}", "Non voglio arrivare a {Q} ma a {P}",
            "Ricalcola mantenendo le tappe ma con arrivo a {P}", "Il nuovo punto di arrivo è {P}"],
        "REMOVE_STOP": [
            "Non voglio più passare dalla tappa {N}", "Non mi interessa più la fermata {N}",
            "La tappa {N} non la facciamo più", "Facciamo il viaggio senza la sosta {N}",
            "Vorrei escludere la tappa {N} dal giro", "Cancella soltanto la fermata {N}",
            "Fai sparire la tappa {N} dall'elenco", "Prosegui senza effettuare la tappa {N}",
            "La fermata {N} è da eliminare", "Non includere più la tappa {N}",
            "Leva dal percorso la sosta {N}", "Rinuncio alla fermata {N}",
            "Non serve più fare la tappa {N}", "Passa oltre la fermata {N} senza farla",
            "Annulla la tappa {N}", "Mantieni le altre fermate ma elimina la tappa {N}"],
        "REMOVE_NEXT": [
            "Vai oltre la prossima sosta", "Non voglio più fare la prossima fermata",
            "La tappa che viene adesso possiamo evitarla", "Salta quella che viene subito dopo",
            "Passiamo direttamente alla tappa successiva alla prossima", "Ignora la fermata imminente",
            "Non fare la prossima sosta", "Evita la tappa che ci aspetta adesso",
            "Prosegui senza la prima fermata ancora da fare", "Cancella la tappa che stiamo per raggiungere",
            "Rinuncio alla prossima fermata", "La prossima sosta non mi interessa più",
            "Non passiamo più dalla prossima tappa", "Togli la prima fermata che manca",
            "Lascia perdere la prossima tappa", "Ometti la prossima sosta",
            "Non abbiamo bisogno della prossima fermata", "Vai direttamente oltre la tappa imminente",
            "La tappa seguente va saltata", "Escludi la prossima fermata dal giro",
            "Non serve raggiungere la prima tappa rimasta", "Facciamo a meno della prossima tappa"],
        "MOVE_UP": [
            "Metti la fermata {I} un posto prima nell'elenco", "Fai in modo che la tappa {I} preceda quella che ora viene prima", 
            "Scambia la fermata {I} con quella che viene prima", "La tappa {I} deve essere fatta un posto prima",
            "Fai la tappa {I} prima della fermata che attualmente la precede", "Diminuisci di uno la posizione della tappa {I}",
            "Porta prima la tappa {I} di un posto", "La fermata {I} va anticipata nell'ordine",
            "Dai precedenza alla tappa {I} spostandola di un posto", "Metti la tappa {I} sopra quella precedente"],
        "MOVE_DOWN": [
            "Metti la fermata {I} un posto più tardi nell'elenco", "Fai in modo che la tappa {I} segua quella che ora viene dopo",
            "Scambia la fermata {I} con quella che viene dopo", "La tappa {I} deve essere fatta un posto dopo",
            "Fai la tappa {I} dopo la fermata che attualmente la segue", "Aumenta di uno la posizione della tappa {I}",
            "Porta dopo la tappa {I} di un posto", "La fermata {I} va posticipata nell'ordine",
            "Ritarda la tappa {I} spostandola di un posto", "Metti la tappa {I} sotto quella successiva"],
        "REJECT": [
            "Non fare nessuna pausa per {S}{T}", "Accantona la proposta di {S}{T}",
            "Lascia perdere la pausa per {S}{T}", "Niente sosta per {S}{T}",
            "Non cercare posti per {S}{T}", "Annulla l'idea di {S}{T}",
            "Non aggiungere la fermata per {S}{T}", "Non mi serve {S}{T}",
            "Non cancellare la fermata {N}", "Mantieni la tappa {N} dove si trova",
            "Non anticipare la tappa {I}", "Non posticipare la fermata {I}",
            "Non sostituire la meta con {P}", "Non impostare {P} come nuovo arrivo",
            "Vorrei {S}{T} e in seguito {S2}", "Organizza sia una pausa per {S} sia una per {S2}{T}",
            "Aggiungi due soste distinte per {S} e {S2}", "Cerca {S} tra meno cinque minuti{B}",
            "Trova {S} fra -5 minuti{B}", "Cerca {S} tra 3,5 km{B}",
            "Cerca {S} con due limiti massimi di cinque e dieci minuti", "Sosta per {S} tra 999 minuti{B}",
            "Calcola un nuovo itinerario verso {P}", "Quanto manca per arrivare a {P}?",
            "Che tempo fa a {P}?", "Mostrami la mappa di {P}", "Forse passiamo da {P}, non ho ancora deciso",
            "Non so se cambiare la meta in {P}", "Non voglio aggiungere {P} come tappa",
            "Non fare modifiche alla tappa {N}", "Sposta la fermata {I} dove capita",
            "Aggiungi {P} e poi cambia destinazione in {Q}", "Salta la tappa {I} e aggiungi {P}"]
    },
    "validation": {
        "service": ["Durante il giro fissiamo una pausa per {S}{T}{B}", "Si può prevedere {S}{T}{B}?",
            "Trova lungo la strada un'occasione per {S}{T}{B}", "Organizziamo una fermata per {S}{T}{B}"],
        "ADD_PLACE": ["Inserisci una visita intermedia a {P}", "Vorrei che facessimo una tappa anche a {P}"],
        "REPLACE_DESTINATION": ["A partire da adesso la meta finale sarà {P}", "Abbandoniamo l'arrivo a {Q}: scegliamo {P}"],
        "REMOVE_STOP": ["La fermata {N} va esclusa dal nostro giro", "Non prevedere più la sosta {N}"],
        "REMOVE_NEXT": ["Ometti la prima tappa non ancora raggiunta", "Procediamo senza la fermata imminente",
            "La prossima tappa è da evitare", "Cancella la prima fermata in programma"],
        "MOVE_UP": ["Anticipa nell'ordine di una posizione la fermata {I}", "Scambia la tappa {I} con la sua antecedente"],
        "MOVE_DOWN": ["Ritarda nell'ordine di una posizione la fermata {I}", "Scambia la tappa {I} con la sua successiva"],
        "REJECT": ["Abbandona il progetto di {S}{T}", "Non escludere la tappa {N}",
            "Conserva la posizione della fermata {I}", "Non rendere {P} la nuova meta",
            "Fissa una pausa per {S} e un'altra per {S2}{T}", "Cerchiamo {S} fra -8 minuti{B}",
            "Fammi un itinerario nuovo per {P}", "Vorrei informazioni su {P}"]
    },
    "blind": {
        "service": ["Nel viaggio in corso troviamo un momento per {S}{T}{B}", "Programma sul nostro giro {S}{T}{B}",
            "Ritagliamo una fermata per {S}{T}{B}", "Lungo l'itinerario individuami un posto per {S}{T}{B}"],
        "ADD_PLACE": ["Facciamo diventare {P} una fermata del giro", "Aggiungerei al tragitto un passaggio da {P}"],
        "REPLACE_DESTINATION": ["Il viaggio deve concludersi a {P} anziché a {Q}", "Come punto finale da questo istante scegli {P}"],
        "REMOVE_STOP": ["Facciamo a meno della fermata {N}", "Non è più necessario includere la tappa {N}"],
        "REMOVE_NEXT": ["Bypassa la prima sosta che dobbiamo ancora fare", "Non occorre fare la fermata che ci aspetta",
            "Passiamo oltre senza raggiungere la prossima tappa", "La fermata subito in programma non ci serve"],
        "MOVE_UP": ["Fai risalire di un posto nell'ordine la fermata {I}", "Inverti l'ordine tra la tappa {I} e quella appena prima"],
        "MOVE_DOWN": ["Fai slittare di un posto nell'ordine la fermata {I}", "Inverti l'ordine tra la tappa {I} e quella appena dopo"],
        "REJECT": ["Dimentica la proposta di {S}{T}", "La sosta {N} deve restare nell'itinerario",
            "La fermata {I} non deve cambiare posizione", "Lascia invariata la meta, non scegliere {P}",
            "Programma una fermata per {S} più una per {S2}{T}", "Individua {S} tra -12 minuti{B}",
            "Vorrei partire per un viaggio diverso verso {P}", "Raccontami qualcosa su {P}"]
    }
}
# Distinct framing increases no-slot variety without counting case/punctuation as new text.
FRAMES = {
    "train": ["{}", "Per favore: {}", "Ho una richiesta: {}", "Moto GPS: {}", "Un cambio al programma: {}", "Vorrei questa modifica: {}",
              "Ascolta: {}", "Se puoi {}", "Quando puoi {}", "Per il giro attuale: {}"],
    "validation": ["{}", "Per piacere: {}", "Ecco la modifica: {}"],
    "blind": ["{}", "Per cortesia: {}", "Sul viaggio di oggi: {}"]
}
# The two labels receive identical slot values, spelling and framing in each pair.
PAIRS = [
    ("MOVE_UP", "MOVE_DOWN", "Anticipa la fermata {I} di un posto", "Posticipa la fermata {I} di un posto", 32),
    ("MOVE_UP", "MOVE_DOWN", "Scambia la tappa {I} con la precedente nell'ordine", "Scambia la tappa {I} con la seguente nell'ordine", 32),
    ("MOVE_UP", "REJECT", "Sposta la tappa {I} un posto prima", "Non spostare la tappa {I} un posto prima", 24),
    ("MOVE_DOWN", "REJECT", "Sposta la tappa {I} un posto dopo", "Non spostare la tappa {I} un posto dopo", 24),
    ("REMOVE_STOP", "REJECT", "Elimina dal giro la tappa {N}", "Non eliminare dal giro la tappa {N}", 48),
    ("REPLACE_DESTINATION", "REJECT", "Imposta adesso {P} come arrivo", "Non impostare adesso {P} come arrivo", 48),
    ("REMOVE_NEXT", "REJECT", "Salta la prossima fermata del giro", "Non saltare la prossima fermata del giro", 10)
]

def canonical(rows):
    return "".join(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n" for r in rows).encode("utf-8")

def stt(text, entities):
    # Preserve sign and decimal separator in numeric literals, including negative values.
    chars, offsets = [], []
    for i, c in enumerate(text):
        before = text[i-1] if i else ""
        after = text[i+1] if i+1 < len(text) else ""
        numeric = ((c in ",." and before.isdigit() and after.isdigit()) or
                   (c in "-−+" and after.isdigit() and not before.isalnum()))
        v = c.lower()
        if c.isspace() or (unicodedata.category(c).startswith("P") and not numeric):
            v = " "
            if not chars or chars[-1] == " ":
                continue
        for ch in v:
            chars.append(ch)
            offsets.append(i)
    if chars and chars[-1] == " ":
        chars.pop()
        offsets.pop()
    clean = "".join(chars)
    result = []
    for e in entities:
        ix = [j for j, i in enumerate(offsets) if e["start"] <= i < e["end"]]
        assert ix
        lo, hi = ix[0], ix[-1]+1
        result.append(dict(role=e["role"], start=lo, end=hi, text=clean[lo:hi]))
    return clean, result

def render(template, rng, action, split):
    kind = action if action in SERVICES else rng.choice(list(SERVICES))
    other = rng.choice([k for k in SERVICES if k != kind])
    p, q = rng.sample(PLACES[split], 2)
    number = rng.choice(a.NUM)
    n = a.fragment(rng.choice(PLACES[split]), "STOP_NAME") if rng.random() < .5 else a.fragment(number, "STOP_NUMBER")
    slots = {"S": a.fragment(rng.choice(SERVICES[kind])), "S2": a.fragment(rng.choice(SERVICES[other])),
             "T": a.timing(rng), "B": a.budget(rng), "P": a.fragment(p, "PLACE"),
             "Q": a.fragment(q), "N": n, "I": a.fragment(number, "STOP_NUMBER")}
    parts, pos = [], 0
    for m in re.finditer(r"\{([A-Z0-9]+)\}", template):
        parts += [a.fragment(template[pos:m.start()]), slots[m.group(1)]]
        pos = m.end()
    parts.append(a.fragment(template[pos:]))
    text, entities = a.join(*parts)
    if action == "REJECT":
        entities = []
    if rng.random() < .6:
        text, entities = stt(text, entities)
    return text, entities

def validate(rows):
    assert len({r["id"] for r in rows}) == len(rows)
    assert len({a.key(r["text"]) for r in rows}) == len(rows)
    counts = Counter((r["split"], r["action"]) for r in rows)
    expected = {(s, action): n for s, quota in QUOTAS.items() for action, n in quota.items()}
    expected["regression", "STOP_COFFEE"] = 4
    assert counts == expected, (counts, expected)
    for r in rows:
        last, roles = 0, []
        for e in sorted(r["entities"], key=lambda x: x["start"]):
            assert e["role"] in ROLES and last <= e["start"] < e["end"] <= len(r["text"])
            assert r["text"][e["start"]:e["end"]] == e["text"]
            last = e["end"]
            roles.append(e["role"])
        action = r["action"]
        assert action in ACTIONS
        if action in SERVICES:
            assert sum(x.startswith("STOP_") for x in roles) <= 1
            assert set(roles) <= {"STOP_TIME", "STOP_DISTANCE", "STOP_HALF", "STOP_SOON",
                                  "MAX_EXTRA_TIME", "MAX_EXTRA_DISTANCE"}
            assert len(roles) == len(set(roles))
        elif action in ("ADD_PLACE", "REPLACE_DESTINATION"):
            assert roles == ["PLACE"]
        elif action == "REMOVE_STOP":
            assert roles in (["STOP_NAME"], ["STOP_NUMBER"])
        elif action in ("MOVE_UP", "MOVE_DOWN"):
            assert roles == ["STOP_NUMBER"]
        else:
            assert not roles
    for s in ("validation", "blind"):
        assert not {a.key(p) for p in PLACES[s]} & {a.key(p) for p in PLACES["train"]}
    assert not {a.key(p) for p in PLACES["validation"]} & {a.key(p) for p in PLACES["blind"]}

def build():
    baseline = a.build()
    actual_sha = hashlib.sha256(canonical(baseline)).hexdigest()
    if actual_sha != BASELINE_SHA:
        raise ValueError(f"V8a corpus changed: {actual_sha}; expected {BASELINE_SHA}")
    # Reserve every old utterance before generating new examples, including discarded training.
    seen = {a.key(r["text"]) for r in baseline}
    rows = []
    for r in baseline:
        if r["split"] == "train":
            # Keep all positive replay. Reject replay excludes decimal corruption; other
            # old rejects remain to preserve broad V7.2 routing / contextual separation.
            if r["action"] == "REJECT" and r["family"].endswith("/4"):
                continue
            rows.append(r.copy())
        else:
            rows.append(dict(r, split="v8a_validation" if r["split"] == "validation" else r["split"]))
    rng = random.Random(SEED)
    counts = Counter((r["split"], r["action"]) for r in rows)

    def append(split, action, text, entities, family):
        n = counts[split, action]
        rows.append(dict(id=f"v8b-{split}-{action}-{n}", split=split, family=family,
                         text=text, action=action, entities=entities))
        counts[split, action] += 1
        seen.add(a.key(text))

    for idx, (left, right, f1, f2, target) in enumerate(PAIRS):
        made = 0
        for attempt in range(10000):
            if made == target:
                break
            frame = FRAMES["train"][attempt % len(FRAMES["train"])]
            seed = rng.randrange(2**32)
            x, xe = render(frame.format(f1), random.Random(seed), left, "train")
            y, ye = render(frame.format(f2), random.Random(seed), right, "train")
            kx, ky = a.key(x), a.key(y)
            if kx == ky or kx in seen or ky in seen:
                continue
            append("train", left, x, xe, f"v8b/train/contrast/{idx}/{made}")
            append("train", right, y, ye, f"v8b/train/contrast/{idx}/{made}")
            made += 1
        if made != target:
            raise RuntimeError(f"Exhausted contrast {idx}: {made}/{target}")

    for split in ("train", "validation", "blind"):
        for action, target in QUOTAS[split].items():
            if counts[split, action] == target:
                continue
            if counts[split, action] > target:
                raise ValueError(f"Replay/contrast exceeds quota {split}/{action}")
            family = "service" if action in SERVICES else action
            forms = FORMS[split][family]
            for attempt in range(100000):
                if counts[split, action] == target:
                    break
                idx = attempt % len(forms)
                frame = FRAMES[split][(attempt // len(forms)) % len(FRAMES[split])]
                template = frame.format(forms[idx])
                text, entities = render(template, rng, action, split)
                if a.key(text) in seen:
                    continue
                append(split, action, text, entities, f"v8b/{split}/{family}/{idx}")
            if counts[split, action] != target:
                raise RuntimeError(f"Exhausted {split}/{action}: {counts[split, action]}/{target}")
    validate(rows)
    # Check that every new signed / decimal literal was preserved by STT.
    for r in rows:
        if not r["family"].startswith("v8b/"):
            continue
        if r["action"] != "REJECT":
            assert not re.search(r"(?<!\w)[-−]\d", r["text"])
        family = r["family"].split("/")
        if len(family) == 4 and family[2] == "REJECT":
            template = FORMS[family[1]]["REJECT"][int(family[3])]
            for literal in re.findall(r"(?<!\w)[-−]\d+|\d+[,.]\d+", template):
                assert literal in r["text"], (r["id"], literal)
    # Frozen comparison rows keep IDs, texts, labels and spans byte-equivalent to V8a,
    # except the explicit rename of the previously inspected validation split.
    frozen = {r["id"]: r for r in baseline if r["split"] != "train"}
    actual = [dict(r, split="validation" if r["split"] == "v8a_validation" else r["split"])
              for r in rows if r["split"] in ("heldout", "v8a_validation", "regression")]
    assert len(actual) == len(frozen) and all(frozen[r["id"]] == r for r in actual)
    return rows

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    # Numeric semantic regression for the corrected STT transformation.
    assert stt("Tra -5 minuti, 3,5 km e 2.5 km.", [])[0] == "tra -5 minuti 3,5 km e 2.5 km"
    rows = build()
    data = canonical(rows)
    args.out.mkdir(parents=True, exist_ok=True)
    file = args.out / "dataset.jsonl"
    if file.exists() and file.read_bytes() != data:
        raise ValueError("Existing different corpus; use a new directory")
    file.write_bytes(data)
    audit = dict(seed=SEED, sha256=hashlib.sha256(data).hexdigest(), baseline_sha256=BASELINE_SHA,
        counts=dict(Counter(r["split"] for r in rows)),
        actions={s: dict(Counter(r["action"] for r in rows if r["split"] == s)) for s in QUOTAS | {"regression": {}}},
        replay=sum(r["split"] == "train" and r["id"].startswith("v8a-") for r in rows),
        contrast_pairs=sum(pair[-1] for pair in PAIRS),
        new_suite_places={s: PLACES[s] for s in ("validation", "blind")},
        split_strategy="V8a frozen benchmarks; new validation/blind wording and place pools; global conservative normalized dedup",
        caveat="Synthetic suites share timing and service lexicons; historical V8a benchmark retains original STT labels.")
    (args.out / "corpus_audit.json").write_text(json.dumps(audit, ensure_ascii=False, indent=2)+"\n", encoding="utf-8")
    print(json.dumps(audit, ensure_ascii=False, indent=2))

if __name__ == "__main__":
    main()
