import sys,json,math,gzip
from pathlib import Path
from collections import defaultdict,Counter
TOLS=(.25,.5,1.)
def key(a,b):return tuple(sorted((tuple(a),tuple(b))))
def coverage(a,b,edges,tol):
    # Local metric projection; intersect each graph segment with the infinite
    # strip around the source segment, then union its projected intervals.
    sx=.111195*math.cos(math.radians((a[1]+b[1])/2e6));sy=.111195
    dx=(b[0]-a[0])*sx;dy=(b[1]-a[1])*sy;L=math.hypot(dx,dy)
    if not L:return 0.,0.
    ux,uy=dx/L,dy/L; intervals=[]
    for c,d in edges:
        x,y=(c[0]-a[0])*sx,(c[1]-a[1])*sy; X,Y=(d[0]-a[0])*sx,(d[1]-a[1])*sy
        p,q=x*ux+y*uy,X*ux+Y*uy; h,k=-x*uy+y*ux,-X*uy+Y*ux
        if max(p,q)<0 or min(p,q)>L:continue
        if h==k:
            if abs(h)>tol:continue
            lo,hi=0.,1.
        else:
            lo,hi=sorted(((-tol-h)/(k-h),(tol-h)/(k-h)));lo=max(0.,lo);hi=min(1.,hi)
            if hi<lo:continue
        u,v=sorted((p+(q-p)*lo,p+(q-p)*hi));u=max(0.,u);v=min(L,v)
        if v>u:intervals.append((u,v))
    end=0.;covered=0.
    for u,v in sorted(intervals):
        if v>end:covered+=v-max(u,end);end=v
    return L,min(L,covered)
def main(prev,work,out):
    prev,work,out=map(Path,(prev,work,out)); totals=Counter();classes=defaultdict(Counter)
    target=out/'delta-candidates.jsonl.gz'
    with gzip.open(target,'wt',compresslevel=6) as delta:
        for i in range(256):
            graph=defaultdict(set);ids=defaultdict(set)
            with (work/f'g{i}').open() as f:
                for line in f:
                    fields=line.rstrip('\n').split('\t');w=int(fields[0]);ns=[int(n) for n in fields[6].split(',') if n];pts=[tuple(map(int,p.split(','))) for p in fields[7:]]
                    graph[w].update(key(a,b) for a,b in zip(pts,pts[1:]))
                    # IDs are ordered but synthetic vertices can be omitted. Never zip IDs to coordinates.
                    ids[w].update(key((a,),(b,)) for a,b in zip(ns,ns[1:]))
            with (prev/f'p{i}').open() as f:
                for line in f:
                    w,t,nodes=json.loads(line);c=classes[t['highway']];edges=graph.get(w,set());pairs=ids.get(w,set());c['ways']+=1;missing=[]
                    if not edges:c['absent_ways']+=1
                    for j,(a,b) in enumerate(zip(nodes,nodes[1:])):
                        A,B=tuple(a[1:]),tuple(b[1:]);L=math.hypot((B[0]-A[0])*.111195*math.cos(math.radians((A[1]+B[1])/2e6)),(B[1]-A[1])*.111195);c['segments']+=1;c['length_m']+=L
                        exact=key(A,B) in edges;idmatch=key((a[0],),(b[0],)) in pairs
                        if exact:c['exact']+=1
                        if idmatch:c['id_pair']+=1
                        if idmatch and not exact:c['id_pair_nonexact']+=1
                        if not edges:c['absent_way_length_m']+=L
                        vals=[]
                        for tol in TOLS:
                            cov=L if exact else coverage(A,B,edges,tol)[1];tag=str(tol);c['covered_m_'+tag]+=cov
                            # Small endpoint gaps from E6 rounding are not silently accepted.
                            if L-cov<=1e-6:c['full_'+tag]+=1
                            vals.append(max(0.,L-cov))
                        if vals[-1]>1e-6:missing.append([j,*vals,idmatch]);c['unproven_segments']+=1
                    if missing:
                        c['candidate_ways']+=1;delta.write(json.dumps(dict(way=w,tags=t,nodes=nodes,unproven=missing),separators=(',',':'))+'\n')
            print('bucket',i+1,'/256',flush=True)
    for c in classes.values():totals.update(c)
    (out/'mn05b-report.json').write_text(json.dumps(dict(schema='mn05b-strip-1',complete=True,totals=totals,classes=classes,delta_gzip_bytes=target.stat().st_size,limitations=['Same-way projected strip coverage, not topology proof; overlapping or parallel segments can match.','ID pairs are evidence only, not coordinate alignment or acceptance.','E6 quantization retained; endpoint gaps counted conservatively.','Full way replacement candidates, not additive delta. Attributes remain MN05a audit.']),indent=2))
if __name__=='__main__':main(*sys.argv[1:])
