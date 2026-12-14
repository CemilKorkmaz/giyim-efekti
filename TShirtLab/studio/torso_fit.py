"""Experimental, bounded row-wise torso fit.

One inverse resampling of original BGRA, no mesh holes, inpainting or physical
cloth simulation. Upper garment and hem are anchored to the uniform fit.
"""
import cv2
import numpy as np

MAX_DELTA=.08

def row_gain(fraction, waist_gain):
    """Continuous differentiable bump: zero deformation before .50 and after .98."""
    if not 1-MAX_DELTA<=waist_gain<=1+MAX_DELTA:
        raise ValueError("Waist gain outside safe bounds")
    t=np.clip((np.asarray(fraction,dtype=np.float32)-.50)/.48,0,1)
    return 1+(waist_gain-1)*np.sin(np.pi*t)**2

def choose_gain(mask, source, target, body):
    from research.warp_compare import Plan
    plan=Plan(source,target,body_only=False)
    x0,y0,x1,y1,_=source
    h=y1-y0
    widths=[];body_widths=[]
    cx=int(round((target[0]+target[2])/2))
    for frac in (.70,.74,.78):
        y=min(mask.shape[0]-1,max(0,int(y0+h*frac)))
        xs=np.flatnonzero(mask[y]>127)
        if len(xs)<2:continue
        ty=int(plan.to_dest_y(y+.5))
        if not 0<=ty<body.shape[0] or not 0<=cx<body.shape[1]:continue
        row=body[ty,:,3]>220
        if not row[cx]:continue
        left=np.flatnonzero(~row[:cx])
        right=np.flatnonzero(~row[cx:])
        l=int(left[-1]+1) if len(left) else 0
        r=int(cx+right[0]) if len(right) else body.shape[1]
        # At waist the connected central body is separate from the arms.
        widths.append(float((xs[-1]-xs[0]+1)*plan.scale))
        body_widths.append(float(r-l))
    if not widths:return 1.,{"reason":"no-reliable-waist-samples"}
    current=float(np.median(widths)); target_width=float(np.median(body_widths))*1.08
    gain=float(np.clip(target_width/max(1.,current),1-MAX_DELTA,1+MAX_DELTA))
    return gain,{"current_waist_width":current,"body_width_with_ease":target_width,
                 "waist_gain":gain,"sample_count":len(widths)}

def warp_torso(src, source, target, out_w, out_h, waist_gain):
    from research.warp_compare import Plan
    plan=Plan(source,target,body_only=False)
    cx=(target[0]+target[2])/2
    sx=(source[0]+source[2])/2
    sh=max(1.,source[3]-source[1])
    # Match the uniform warp's sampling convention exactly.
    ss=2
    dy=(np.arange(out_h*ss,dtype=np.float32)+.5)/ss
    dx=(np.arange(out_w*ss,dtype=np.float32)+.5)/ss
    sy=plan.to_src_y(dy)
    k=plan.scale*row_gain((sy-source[1])/sh,waist_gain)
    mx=((dx[None,:]-cx)/k[:,None]+sx-.5).astype(np.float32)
    my=np.repeat((sy-.5)[:,None],out_w*ss,axis=1).astype(np.float32)
    a=src[:,:,3:4].astype(np.float32)/255
    prem=np.concatenate((src[:,:,:3]*a,src[:,:,3:4]),axis=2).astype(np.float32)
    sampled=cv2.remap(prem,mx,my,cv2.INTER_LINEAR,borderMode=cv2.BORDER_CONSTANT,borderValue=(0,0,0,0))
    small=cv2.resize(sampled,(out_w,out_h),interpolation=cv2.INTER_AREA)
    alpha=small[:,:,3:4]
    rgb=np.divide(small[:,:,:3]*255,np.maximum(alpha,1e-6),out=np.zeros_like(small[:,:,:3]),where=alpha>0)
    result=np.clip(np.concatenate((rgb,alpha),axis=2),0,255).astype(np.uint8)
    result[result[:,:,3]==0,:3]=0
    # Measure the same deformation, not the prior uniform plan.
    ys,xs=np.where(src[:,:,3]>127)
    if len(xs):
        sy=ys.astype(np.float32)+.5
        sxp=xs.astype(np.float32)+.5
        x=(sxp-sx)*plan.scale*row_gain((sy-source[1])/sh,waist_gain)+cx
        y=plan.to_dest_y(sy)
        ix=np.clip(np.floor(x).astype(int),0,out_w-1)
        iy=np.clip(np.floor(y).astype(int),0,out_h-1)
        inside=(x>=0)&(x<out_w)&(y>=0)&(y<out_h)
        painted=cv2.dilate((result[:,:,3]>40).astype(np.uint8),np.ones((3,3),np.uint8))>0
        coverage=float((inside&painted[iy,ix]).mean())
        max_shift=float(np.max(np.abs((sxp-sx)*plan.scale*(row_gain((sy-source[1])/sh,waist_gain)-1))))
    else:coverage=None;max_shift=0.
    return result,{"waist_gain":float(waist_gain),"forward_coverage":coverage,
                   "max_horizontal_shift_px":max_shift,"max_horizontal_strain":abs(float(waist_gain)-1),
                   "method":"bounded row-wise waist deformation; upper garment and hem anchored"}
