"""unpsarc.py <data.arc> <novo diretório>: extrai um PSARC (zlib) do Vita"""
import sys,struct,zlib,os
f=open(sys.argv[1],'rb'); out=os.path.abspath(sys.argv[2]); os.makedirs(out)
m,v,comp,toc,es,n,bs,fl=struct.unpack('>4sI4sIIIII',f.read(32)); assert m==b'PSAR' and comp==b'zlib'
ent=[]
for i in range(n):
    e=f.read(es); ent.append((struct.unpack('>I',e[16:20])[0],int.from_bytes(e[20:25],'big'),int.from_bytes(e[25:30],'big')))
w=2 if bs<=65536 else 3 if bs<=1<<24 else 4; t=f.read(toc-f.tell()); z=[int.from_bytes(t[i:i+w],'big') for i in range(0,len(t)-w+1,w)]
def get(k):
    b,size,off=ent[k]; f.seek(off); o=b''
    while len(o)<size:
        c=z[b] or bs; d=f.read(c); b+=1
        if d[:1]==b'\x78' and len(d)>=2 and (d[0]*256+d[1])%31==0:
            try: d=zlib.decompress(d)
            except zlib.error: pass
        o+=d
    return o[:size]
names=get(0).decode().split('\n')
for k,name in enumerate(names,1):
    p=os.path.normpath(os.path.join(out,name.strip().lstrip('/')))
    assert p.startswith(out+os.sep)
    os.makedirs(os.path.dirname(p),exist_ok=True); open(p,'wb').write(get(k))
print(len(names),'files')
