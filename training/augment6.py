"""Simulate distant cameras, winter haze and partial obstructions."""
from features import *
def variants(image,key):
 rng=np.random.default_rng(int(hashlib.sha256(key.encode()).hexdigest()[:8],16))
 src=np.float32([[0,0],[383,0],[383,383],[0,383]])
 poses=[
   (np.float32([[14,53],[360,18],[379,330],[25,374]]),104,.13,False),
   (np.float32([[45,10],[336,12],[383,343],[0,337]]),72,.18,False),
   (np.float32([[14,24],[375,35],[356,383],[20,347]]),125,.08,True)
 ]
 for idx,(dst,size,fog,occluded) in enumerate(poses):
  dst=dst+rng.uniform(-7,7,(4,2)).astype('float32')
  warped=cv.warpPerspective(image,cv.getPerspectiveTransform(src,dst),(384,384),
                            borderMode=cv.BORDER_REFLECT_101)
  small=cv.resize(warped,(size,size),interpolation=cv.INTER_AREA)
  small=cv.GaussianBlur(small,(3,3),.55)
  small=cv.addWeighted(small,1-fog,np.full_like(small,212),fog,0)
  if occluded:
   x=int(rng.choice([.08,.82])*size)
   small[:,x:x+size//10]=np.uint8(rng.integers(75,145))
  _,encoded=cv.imencode('.jpg',small,[cv.IMWRITE_JPEG_QUALITY,62+idx*8])
  yield cv.imdecode(encoded,cv.IMREAD_COLOR)
if __name__=='__main__':
 path=Path('aug6');path.mkdir(exist_ok=True)
 net=make((A/'car_classifier.tflite').read_bytes())
 for i,photo in enumerate(sorted(Path('sq').glob('*.png'))):
  dst=path/(photo.stem+'.npy')
  if dst.exists():continue
  image=cv.resize(cv.imread(str(photo)),(384,384))
  feats=[net(prepare(a[:,:,::-1].copy()))[1] for a in variants(image,photo.stem)]
  np.save(dst,np.stack(feats))
  if i%100==0:print(i,flush=True)
