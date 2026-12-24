"""gxt.py <arquivo com GXT> <saida.png>: DXT1/3/5 e 8888, linear ou swizzled"""
import struct,sys,io
import numpy as np
from PIL import Image
def morton(w,h,pw,ph):
    X,Y=np.meshgrid(np.arange(w),np.arange(h)); m=min(pw,ph).bit_length()-1; idx=np.zeros_like(X)
    for i in range(m): idx|=((Y>>i)&1)<<(2*i); idx|=((X>>i)&1)<<(2*i+1)
    return idx|(((X>>m) if pw>ph else (Y>>m))<<(2*m))
p2=lambda n:1<<(n-1).bit_length() if n>1 else 1
def decode(d):
    g=d.index(b'GXT\0'); off=struct.unpack_from('<I',d,g+0x20)[0]; typ,fmt,w,h=struct.unpack_from('<IIHH',d,g+0x30); data=d[g+off:]; k=fmt>>24
    if k in(0x85,0x86,0x87):
        bs=8 if k==0x85 else 16; bw,bh=(w+3)//4,(h+3)//4
        if typ==0 or typ==0x40000000: a=np.frombuffer(data,np.uint8,p2(bw)*p2(bh)*bs).reshape(-1,bs)[morton(bw,bh,p2(bw),p2(bh)).ravel()]
        else: a=np.frombuffer(data,np.uint8,bw*bh*bs)
        four={0x85:b'DXT1',0x86:b'DXT3',0x87:b'DXT5'}[k]
        hdr=b'DDS '+struct.pack('<7I44x',124,0x1007,h,w,0,0,0)+struct.pack('<2I4s5I',32,4,four,0,0,0,0,0)+struct.pack('<5I',0x1000,0,0,0,0)
        return Image.open(io.BytesIO(hdr+a.tobytes())).convert('RGBA')
    if k==0x0c:
        if typ==0: a=np.frombuffer(data,np.uint8,p2(w)*p2(h)*4).reshape(-1,4)[morton(w,h,p2(w),p2(h)).ravel()].reshape(h,w,4)
        else: s=(w+7)&~7; a=np.frombuffer(data,np.uint8,s*h*4).reshape(h,s,4)[:,:w]
        sw=(fmt>>12)&7; o={0:[0,1,2,3],1:[2,1,0,3],2:[3,2,1,0],3:[1,2,3,0]}.get(sw,[0,1,2,3]); return Image.fromarray(a[...,o].copy(),'RGBA')
    raise SystemExit(f'{sys.argv[1]}: formato {fmt:#x} tipo {typ:#x} {w}x{h}')
if __name__=='__main__': im=decode(open(sys.argv[1],'rb').read()); im.save(sys.argv[2]); print(sys.argv[1].split('/')[-1],im.size)
