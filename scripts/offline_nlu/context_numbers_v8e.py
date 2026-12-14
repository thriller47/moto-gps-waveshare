"""Deterministic Italian stop-index parsing; no target inference from missing spans."""
import re
import unicodedata

UNITS=["","uno","due","tre","quattro","cinque","sei","sette","otto","nove"]
TEENS=["dieci","undici","dodici","tredici","quattordici","quindici","sedici","diciassette","diciotto","diciannove"]
TENS=["","","venti","trenta","quaranta","cinquanta","sessanta","settanta","ottanta","novanta"]
FIRST=["","primo","secondo","terzo","quarto","quinto","sesto","settimo","ottavo","nono",
       "decimo","undicesimo","dodicesimo","tredicesimo","quattordicesimo","quindicesimo",
       "sedicesimo","diciassettesimo","diciottesimo","diciannovesimo","ventesimo"]

def cardinal(n):
    if n<10: return UNITS[n]
    if n<20: return TEENS[n-10]
    base=TENS[n//10]; u=n%10
    return (base[:-1] if u in (1,8) else base)+UNITS[u]

def ordinal(n,female=True):
    if n<=20: word=FIRST[n]
    else:
        card=cardinal(n)
        word=(card if n%10 in (3,6) else card[:-1])+"esimo"
    return word[:-1]+("a" if female else "o")

def folded(value):
    return "".join(ch for ch in unicodedata.normalize("NFD",value.casefold())
                   if unicodedata.category(ch)!="Mn")

WORDS={cardinal(n):n for n in range(1,100)}
WORDS.update({ordinal(n,f):n for n in range(1,100) for f in (True,False)})

# Prefix is metadata, not the annotated numeric core.
MARKER=re.compile(r"(?:(?:numero|num\.?)\s+|n[.°º]\s*|n\s+)",re.I)
DIGITS=re.compile(r"[0-9]{1,2}(?:[ªº°])?")
def core(value):
    """Return (index, relative start, relative end) or None."""
    if not isinstance(value,str): return None
    start=len(value)-len(value.lstrip()); end=len(value.rstrip())
    s=value[start:end]
    m=MARKER.match(s)
    if m:
        start+=m.end(); s=s[m.end():]
    if not s: return None
    if DIGITS.fullmatch(s):
        n=int(s.rstrip("ªº°"))
    else:
        n=WORDS.get(folded(s))
    if n is None or not 1<=n<=99: return None
    return n,start,end

def parse(value):
    result=core(value)
    return result[0] if result else None

CARDINALS=[cardinal(n) for n in range(1,100)]
ORDINALS=[ordinal(n) for n in range(1,100)]
# Exact marker-only spans can be stripped only next to a recognized numeric core.
def marker_only(value):
    return re.fullmatch(r"(?:numero|num\.?|n(?:[.°º])?)",value.strip(),re.I) is not None
