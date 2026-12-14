/* Small dependency-free ZIP writer (stored entries, CRC-32). Runs only in user's browser. */
function makeZip(entries){
  const chunks=[],central=[],enc=new TextEncoder();let offset=0,centralSize=0;
  const crc32=data=>{let c=0xffffffff;for(const b of data){c^=b;for(let k=0;k<8;k++)c=(c>>>1)^((c&1)?0xedb88320:0);}return (c^0xffffffff)>>>0;};
  const header=(size,fields)=>{const a=new Uint8Array(size),v=new DataView(a.buffer);for(const [p,n,width] of fields)width===2?v.setUint16(p,n,true):v.setUint32(p,n,true);return a;};
  for(const [name,data] of entries){
    const n=enc.encode(name),c=crc32(data),size=data.length;
    const l=header(30,[[0,0x04034b50,4],[4,20,2],[6,0x800,2],[12,33,2],[14,c,4],[18,size,4],[22,size,4],[26,n.length,2]]);
    const d=header(46,[[0,0x02014b50,4],[4,20,2],[6,20,2],[8,0x800,2],[14,33,2],[16,c,4],[20,size,4],[24,size,4],[28,n.length,2],[42,offset,4]]);
    chunks.push(l,n,data);central.push(d,n);offset+=l.length+n.length+size;centralSize+=d.length+n.length;
  }
  const e=header(22,[[0,0x06054b50,4],[8,entries.length,2],[10,entries.length,2],[12,centralSize,4],[16,offset,4]]);
  const out=new Uint8Array(offset+centralSize+e.length);let pos=0;for(const x of [...chunks,...central,e]){out.set(x,pos);pos+=x.length;}return out;
}
if(typeof module!=='undefined')module.exports=makeZip;
