/* Local, non-destructive brush editor. All inputs are from the selected result. */
async function openMaskEditor(parent,data,onResult,onClose){
 const panel=document.createElement('section');panel.className='mask-editor';parent.append(panel);
 const status=document.createElement('p');status.setAttribute('role','status');status.textContent='Maske hazırlanıyor.';panel.append(status);
 const controls=document.createElement('div');controls.className='controls';panel.append(controls);
 const button=(label,fn)=>{const b=document.createElement('button');b.textContent=label;b.onclick=fn;controls.append(b);return b;};
 let closed=false,busy=false;
 button('Kapat',()=>{if(busy)return;closed=true;panel.remove();onClose();});
 try{
  const load=src=>new Promise((resolve,reject)=>{const im=new Image();im.onload=()=>resolve(im);im.onerror=reject;im.src='data:image/png;base64,'+src;});
  const original=await load(data.images['01-original']);
  const initial=await load(data.images['04-refined-mask']);
  if(closed)return;
  const w=original.naturalWidth,h=original.naturalHeight;
  const make=()=>{const c=document.createElement('canvas');c.width=w;c.height=h;return c;};
  const mask=make(),overlay=make(),view=make();
  const m=mask.getContext('2d',{willReadFrequently:true}),o=overlay.getContext('2d'),v=view.getContext('2d');
  m.fillStyle='#000';m.fillRect(0,0,w,h);m.drawImage(initial,0,0);
  const initialPixels=m.getImageData(0,0,w,h);
  const bounds=data.report.selected_person_roi||null;
  let add=true,active=false,last=null,undo=null;
  const radius=document.createElement('input');radius.type='range';radius.min=2;radius.max=60;radius.value=12;
  const radiusLabel=document.createElement('label');radiusLabel.append('Fırça yarıçapı (px)',radius);controls.append(radiusLabel);
  const addBtn=button('Kumaş ekle',()=>{add=true;sync();});
  const eraseBtn=button('Kumaş sil',()=>{add=false;sync();});
  const undoBtn=button('Geri al',()=>{if(undo){m.putImageData(undo,0,0);undo=null;redraw();sync();}});
  button('İlk maskeye dön',()=>{undo=m.getImageData(0,0,w,h);m.putImageData(initialPixels,0,0);redraw();sync();});
  function sync(){addBtn.className=add?'primary':'';eraseBtn.className=add?'':'primary';undoBtn.disabled=!undo||busy;}
  function redraw(){
   v.clearRect(0,0,w,h);v.drawImage(original,0,0);
   o.globalCompositeOperation='source-over';o.clearRect(0,0,w,h);o.drawImage(mask,0,0);
   // Black and white mask is opaque; convert its luminance into overlay alpha.
   const pixels=o.getImageData(0,0,w,h),d=pixels.data;
   for(let i=0;i<d.length;i+=4){const alpha=d[i];d[i]=45;d[i+1]=210;d[i+2]=100;d[i+3]=Math.round(alpha*.36);}
   o.putImageData(pixels,0,0);v.drawImage(overlay,0,0);
   if(bounds){v.strokeStyle='#175cd3';v.lineWidth=2;v.strokeRect(bounds[0],bounds[1],bounds[2]-bounds[0],bounds[3]-bounds[1]);}
  }
  function coord(e){const r=view.getBoundingClientRect();return [(e.clientX-r.left)*w/r.width,(e.clientY-r.top)*h/r.height];}
  function stroke(from,to){
   m.save();
   if(bounds){m.beginPath();m.rect(bounds[0],bounds[1],bounds[2]-bounds[0],bounds[3]-bounds[1]);m.clip();}
   m.strokeStyle=m.fillStyle=add?'#fff':'#000';m.lineWidth=2*Number(radius.value);m.lineCap='round';m.lineJoin='round';
   m.beginPath();m.moveTo(...from);m.lineTo(...to);m.stroke();m.beginPath();m.arc(to[0],to[1],Number(radius.value),0,Math.PI*2);m.fill();m.restore();
   redraw();
  }
  view.setAttribute('aria-label','Tişört maskesi düzenleme alanı');
  view.onpointerdown=e=>{if(busy||active||e.button!==0)return;undo=m.getImageData(0,0,w,h);active=true;last=coord(e);view.setPointerCapture(e.pointerId);stroke(last,last);sync();};
  view.onpointermove=e=>{if(!active||busy)return;const next=coord(e);stroke(last,next);last=next;};
  view.onpointerup=view.onpointercancel=view.onlostpointercapture=()=>{active=false;last=null;};
  const sourceBytes=Uint8Array.from(atob(data.images['01-original']),c=>c.charCodeAt(0));
  const apply=button('Düzenlenmiş maskeyle giydir',async()=>{
   if(busy||active)return;busy=true;controls.querySelectorAll('button,input').forEach(x=>x.disabled=true);status.textContent='Model çalıştırmadan önizleme hazırlanıyor.';
   try{
    const blob=await new Promise((resolve,reject)=>mask.toBlob(b=>b?resolve(b):reject(Error('Maske PNG üretilemedi')),'image/png'));
    const form=new FormData();form.append('file',new Blob([sourceBytes],{type:'image/png'}),'source.png');form.append('mask',blob,'mask.png');form.append('mode',data.report.mode);form.append('bounds',JSON.stringify(bounds));
    const res=await fetch('/api/refit',{method:'POST',body:form});const result=await res.json();
    if(!res.ok)throw Error(result.detail||res.status);
    onResult(result);status.textContent='Yeni sonuç aşağıda oluşturuldu. İlk otomatik sonuç korundu.';
   }catch(e){status.textContent=e.message;}finally{busy=false;controls.querySelectorAll('button,input').forEach(x=>x.disabled=false);sync();}
  });apply.className='primary';
  panel.append(view);sync();redraw();
  status.textContent='Yeşil alan seçili kumaştır. Yalnızca gerçekten görünen kumaşı ekleyin; eksik veya örtülü kumaşı çizmek doğru bir rekonstrüksiyon değildir.';
 }catch(e){status.textContent='Editör açılamadı: '+(e.message||'görüntü yüklenemedi');}
}
