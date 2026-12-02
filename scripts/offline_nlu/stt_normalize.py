"""Normalize spoken utterances without losing character-level annotation alignment."""
import unicodedata

def normalize_row(row):
    source=row["text"]
    chars=[]; origins=[]
    for i,c in enumerate(source):
        for x in c.lower():
            if unicodedata.category(x).startswith("P") or x.isspace():
                if chars and chars[-1]!=" ":
                    chars.append(" "); origins.append(i)
            else:
                chars.append(x); origins.append(i)
    if chars and chars[-1]==" ":
        chars.pop(); origins.pop()
    text="".join(chars)
    entities=[]
    for e in row["entities"]:
        indices=[i for i,o in enumerate(origins) if e["start"]<=o<e["end"] and chars[i]!=" "]
        if not indices: raise ValueError(f"{row['id']}: empty normalized entity {e}")
        start,end=indices[0],indices[-1]+1
        entities.append(dict(e,start=start,end=end,text=text[start:end]))
    return dict(row,text=text,entities=entities)

def normalized_key(text):
    return normalize_row({"text":text,"entities":[]})["text"]

def signature(row):
    return (tuple(sorted(row["tags"])),tuple((e["role"],e["start"],e["end"]) for e in row["entities"]))

def self_test():
    text="Vai a L’Aquila, via Roma 8/A!"
    start=text.index("L")
    row={"id":"test","text":text,"entities":[{"role":"DESTINATION","start":start,"end":len(text)-1,"text":text[start:-1]}]}
    n=normalize_row(row)
    assert n["text"]=="vai a l aquila via roma 8 a"
    assert n["entities"][0]["text"]=="l aquila via roma 8 a"
    assert normalize_row(n)==n
    assert n["text"][n["entities"][0]["start"]:n["entities"][0]["end"]]==n["entities"][0]["text"]
if __name__=="__main__": self_test()
