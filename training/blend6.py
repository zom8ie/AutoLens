exec(open('train6.py').read().split('for factor in')[0])
source=np.load('candidate6_0.2.npz')
for weight in (0,.25,.40):
 w=source['weights'].copy()
 for j,n in enumerate(names):
  if n in old_names:
   w[:,j]=(1-weight)*w[:,j]+weight*old['weights'][:,old_names.index(n)]
 for t in (.60,.63,.65):
  for idx in (common,val):
   labs=np.array([rows[i][1] for i in idx])
   report(w,names,X[idx],labs,f'{weight} {t} clean',idx,t)
   report(w,names,aug[idx].reshape(-1,1280),labs.repeat(3),f'{weight} {t} degraded',idx,t)
 np.savez('blend6_'+str(weight)+'.npz',weights=w.astype('float32'),names=np.array(names))
