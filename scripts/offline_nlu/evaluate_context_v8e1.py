"""Live adapter for the frozen V8e network and V8e.1 policy."""
from evaluate_context_v8e import candidate as v8e_candidate, normalize_pair, decode, joint_pair, keys
from context_policy_v8e1 import refine

def candidate(row,raw,conditioned):
    base,why=v8e_candidate(row,raw,conditioned)
    rn,cn,normalization_error,_=normalize_pair(row,raw,conditioned)
    if normalization_error:
        return base,why
    p,reason,_=refine(row["text"],rn,cn,base,why)
    return p,reason
