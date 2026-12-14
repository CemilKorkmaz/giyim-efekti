"""Bounded color-assisted edge matte, experimental.

Only a 2-pixel boundary band may change. Interior RGB and the semantic
binary mask are untouched. No hidden textile reconstruction.
"""
import cv2
import numpy as np

def _nearest_colors(image, known):
    # Each known pixel is its own nearest-zero label.
    _, labels=cv2.distanceTransformWithLabels((~known).astype(np.uint8),cv2.DIST_L2,5,labelType=cv2.DIST_LABEL_PIXEL)
    table=np.zeros((int(labels.max())+1,3),np.float32)
    table[labels[known]]=image[known]
    return table[labels]

def refine_edge(bgr, mask, allowed=None, radius=2):
    if bgr.shape[:2]!=mask.shape or bgr.ndim!=3 or bgr.shape[2]!=3:
        raise ValueError("Invalid edge input shape")
    if radius not in (1,2,3):raise ValueError("Unsupported edge radius")
    inside=mask>127
    if allowed is not None:
        if allowed.shape!=mask.shape:raise ValueError("ROI shape mismatch")
        inside=inside & (allowed>0)
    output=np.dstack((bgr.copy(),inside.astype(np.uint8)*255))
    output[~inside,:3]=0
    kernel=np.ones((2*radius+1,2*radius+1),np.uint8)
    core=cv2.erode(inside.astype(np.uint8),kernel,borderType=cv2.BORDER_CONSTANT,borderValue=0)>0
    support=cv2.dilate(inside.astype(np.uint8),kernel)>0
    if allowed is not None:support &= allowed>0
    outside=~support
    band=support & ~core
    stats={"radius_px":radius,"band_pixels":int(band.sum()),"reliable_pixels":0,
           "alpha_changed_pixels":0,"core_rgb_changed_pixels":0,"outside_support_alpha_pixels":0}
    if not core.any() or not outside.any() or not band.any():return output,stats
    image=bgr.astype(np.float32)
    f=_nearest_colors(image,core)[band]
    b=_nearest_colors(image,outside)[band]
    c=image[band]
    delta=f-b
    denom=np.sum(delta*delta,axis=1)
    a=np.clip(np.sum((c-b)*delta,axis=1)/np.maximum(denom,1),0,1)
    residual=np.linalg.norm(c-(b+a[:,None]*delta),axis=1)
    # Low contrast or colors not explained by local F/B: retain hard mask.
    reliable=(denom>=35**2)&(residual<=22)
    original_alpha=output[:,:,3][band].copy()
    alpha=original_alpha.copy()
    alpha[reliable]=np.rint(a[reliable]*255).astype(np.uint8)
    colors=output[:,:,:3][band].copy()
    # Remove contaminating background color only at demonstrably mixed edges.
    mixed=reliable&(alpha>0)&(alpha<255)
    colors[mixed]=np.rint(f[mixed]).astype(np.uint8)
    # An entirely opaque observed pixel must retain its original color.
    opaque=reliable&(alpha==255)
    colors[opaque]=bgr[band][opaque]
    colors[alpha==0]=0
    output[:,:,3][band]=alpha
    output[:,:,:3][band]=colors
    stats.update({"reliable_pixels":int(reliable.sum()),
                  "alpha_changed_pixels":int((alpha!=original_alpha).sum()),
                  "core_rgb_changed_pixels":int(np.any(output[core,:3]!=bgr[core],axis=1).sum()),
                  "outside_support_alpha_pixels":int(np.count_nonzero(output[~support,3]))})
    return output,stats

def forward_coverage_exact(cut, source, target, out, plain=False):
    """Coverage of source pixel centres using the SAME Plan mode as rasterization."""
    from research.warp_compare import Plan
    plan=Plan(source,target,body_only=not plain)
    ys,xs=np.where(cut[:,:,3]>127)
    if not len(xs):return None
    sy=ys.astype(np.float32)+.5
    sx=xs.astype(np.float32)+.5
    dx=(sx-(source[0]+source[2])/2)*plan.gain(sy)+(target[0]+target[2])/2
    dy=plan.to_dest_y(sy)
    h,w=out.shape[:2]
    ix=np.clip(np.floor(dx).astype(int),0,w-1)
    iy=np.clip(np.floor(dy).astype(int),0,h-1)
    painted=cv2.dilate((out[:,:,3]>40).astype(np.uint8),np.ones((3,3),np.uint8))>0
    return float((painted[iy,ix]&(dx>=0)&(dx<w)&(dy>=0)&(dy<h)).mean())
