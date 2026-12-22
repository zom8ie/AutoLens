from pathlib import Path
import flatbuffers,numpy as np,cv2 as cv,sys,json,time,zipfile,hashlib
import ai_edge_litert.schema_py_generated as schema
from ai_edge_litert.interpreter import Interpreter
A=Path('../autolens/app/src/main/assets')
def base():
 b=Path('../cv/car_classifier.tflite').read_bytes()
 assert hashlib.sha256(b).hexdigest()=='dc194f500890f7aaa96f80222fed246784cffed052e3dc173f6bfc4ac0edb825'
 return schema.ModelT.InitFromObj(schema.Model.GetRootAsModel(b,0))
def pack(model):
 builder=flatbuffers.Builder(48000000)
 offset=model.Pack(builder)
 builder.Finish(offset,b'TFL3')
 return bytes(builder.Output())
def make(src):
 a=Interpreter(model_content=src,num_threads=2)
 a.allocate_tensors()
 def run(img):
  a.set_tensor(a.get_input_details()[0]['index'],img[None].copy())
  a.invoke()
  return [a.get_tensor(i['index'])[0] for i in a.get_output_details()]
 return run
def network():
 m=base();g=m.subgraphs[0]
 g.outputs=np.array([1225,1224,1216],dtype='int32')
 return make(pack(m))
def boxes(im,detect):
 h,w=im.shape[:2]; ratio=np.clip(w/h,1/1.38,1.38)
 dx=round(160*(1-min(1,w/h/ratio)));dy=round(160*(1-min(1,h*ratio/w)))
 inp=np.full((320,320,3),127,'uint8');inp[dy:320-dy,dx:320-dx]=cv.resize(im,(320-2*dx,320-2*dy))
 boxes,cl,sc,_=detect(inp)
 out=[]
 for (y,x,b,r),c,s in zip(boxes,cl,sc):
  if c not in [2,7] or s<.46:continue
  x,y,r,b=np.floor(.5+np.clip(([x,y,r,b]*np.array([320]*4)-[dx,dy]*2)/([320-2*dx,320-2*dy]*2),0,1)*[w,h,w,h]).astype(int)
  if r-x<65 or b-y<48 or (r-x)*(b-y)<.009*w*h:continue
  out.append([x,y,r,b])
 return sorted(out,key=lambda a:-(a[2]-a[0])*(a[3]-a[1]))
def crop(rgb,box):
 h,w=rgb.shape[:2];x,y,r,b=box
 z=min(max(r-x,b-y),h,w);l=min(max(0,(x+r-z+1)//2),w-z);u=min(max(0,(y+b-z+1)//2),h-z)
 return rgb[u:u+z,l:l+z]
def prepare(p):
 p=cv.resize(p,(384,384)).astype('float32')
 return ((p/255-[.485,.456,.406])/[.229,.224,.225]).astype('float32')
def crops(rgb,detect,key):
 best=boxes(rgb,detect)
 h,w=rgb.shape[:2]
 if best:
  x,y,r,b=best[0]
  if (r-x)*(b-y)>.11*h*w:
   return crop(rgb,best[0]),rgb[y:b,x:r]
 return None,None
if __name__=='__main__':
 Path('vec').mkdir(exist_ok=True);Path('sq').mkdir(exist_ok=True)
 detect=make((A/'vehicles.tflite').read_bytes());mobile=make((A/'appearance.tflite').read_bytes());net=network()
 files=json.load(open('files.json'))
 for i,key in enumerate(files):
  f=Path('pics/'+key+'.jpg');out=Path('vec/'+key+'.npz')
  if out.exists():continue
  for _ in range(90):
   if f.exists() and f.stat().st_size>1024:break
   if i+5<len(files) and Path('pics/'+list(files)[i+5]+'.jpg').exists():break
   if Path('done').exists():break
   time.sleep(.6)
  if not f.exists():continue
  rgb=cv.imread(str(f))
  if rgb is None:continue
  sq,im=crops(rgb[:,:,::-1].copy(),detect,key)
  if sq is None: continue
  cv.imwrite('sq/'+key+'.png',sq[:,:,::-1])
  mobilevec=mobile(cv.resize(im,(224,224)).astype('float32')/127.5-1.)[0]
  a,h1,h2=net(prepare(sq))
  np.savez(out,l=a,x=h1,y=h2,m=mobilevec)
  if not i%20: print(i,key,np.linalg.norm(h1),np.linalg.norm(h2),flush=True)
