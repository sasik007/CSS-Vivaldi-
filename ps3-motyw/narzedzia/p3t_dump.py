import struct,sys
d=open(sys.argv[1],'rb').read()
v=struct.unpack('>4sI12I',d[:0x38])
tree=(v[2],v[3]);ids=(v[4],v[5]);strs=(v[6],v[7]);ints=(v[8],v[9]);flts=(v[10],v[11]);files=(v[12],v[13])
def S(o):
    b=d[strs[0]+o:];return b[:b.index(0)].decode()
def ID(o):
    b=d[ids[0]+o:];return (struct.unpack('>I',b[:4])[0], b[4:b.index(0,4)].decode())
def el(off,dep):
    b=tree[0]+off
    name,na,par,prev,nxt,fc,lc=struct.unpack('>7i',d[b:b+28])
    print('  '*dep+f'<{S(name)}> @{off} attrs={na} par={par} prev={prev} next={nxt} fc={fc} lc={lc}')
    for i in range(na):
        an,t,x,y=struct.unpack('>4I',d[b+28+16*i:b+44+16*i])
        if t==3: val=repr(d[strs[0]+x:strs[0]+x+y].decode(errors='replace'))
        elif t==6: val=f'file off={x} size={y} magic={d[files[0]+x:files[0]+x+8]}'
        elif t in(7,8): val=f'id {ID(x)} y={y}'
        elif t==2: val=struct.unpack('>f',struct.pack('>I',x))[0],y
        else: val=(x,y)
        print('  '*dep+f'   {S(an)} t={t} {val}')
    c=fc
    while c!=-1:
        el(c,dep+1); c=struct.unpack('>i',d[tree[0]+c+16:tree[0]+c+20])[0]
el(0,0)
print('idtable raw',d[ids[0]:ids[0]+ids[1]])
print('header tail',d[0x38:0x40].hex())
