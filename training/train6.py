from features import *
import collections
groups={0:'Haval Jolion',1:'Geely Coolray / Belgee X50',54:'Geely Coolray / Belgee X50',2:'Haval F7',3:'Chery Tiggo 7 Pro',4:'Lada XRAY',5:'Lada Largus',6:'УАЗ Патриот',7:'Škoda Yeti',8:'Hyundai Solaris',9:'Hyundai Solaris',10:'Volkswagen Polo седан',11:'Lada Vesta',35:'Lada Vesta',58:'Lada Vesta',16:'Lada Granta',57:'Lada Granta',19:'Li L9',20:'Renault Duster',28:'Renault Duster',21:'Geely Monjaro',23:'Renault Logan',45:'Renault Logan',24:'Chevrolet Niva',26:'Renault Kaptur',27:'Kia Rio',56:'Kia Rio',36:'Renault Sandero',39:'Lada 2107',41:'Lada Priora',66:'Lada Priora',67:'Lada Priora',42:'Lada Kalina',68:'Lada Kalina',69:'Lada Kalina',70:'Lada Kalina',71:'Lada Kalina',72:'Lada Kalina',47:'Hyundai Creta',48:'Ford Focus',63:'Ford Focus',49:'Chevrolet Lacetti',50:'Daewoo Nexia',51:'Lada Iskra',52:'Tenet T7',53:'Tenet T4',59:'Lada Niva Travel',60:'Lada Niva Legend',62:'Москвич 3',64:'Lada 2114',73:'Lada 2115',74:'Lada 2109',76:'Lada 2106'}
groups.update({12:'Kia Sportage',13:'Nissan Qashqai',14:'Volkswagen Tiguan',17:'Škoda Octavia',31:'Volkswagen Passat',38:'Hyundai Tucson',61:'Škoda Rapid',77:'Toyota Corolla',79:'Kia Ceed',80:'Kia Ceed',82:'Volkswagen Passat',83:'Ford Focus',84:'Chevrolet Cruze',86:'Škoda Octavia',87:'Škoda Rapid',88:'Nissan Qashqai',91:'Hyundai Tucson',94:'Hyundai Solaris',95:'Lada 2112',96:'Lada 2110',97:'Lada 2114',98:'Lada 2115',99:'Lada 2109'})
groups.update({100:'GAC GS8 II',101:'GAC GS8 I',102:'Hyundai Palisade',103:'Kia Sorento',104:'Hyundai Santa Fe',105:'Škoda Fabia',108:'Toyota Land Cruiser Prado',110:'Haval Dargo',111:'Omoda C5',114:'Exeed TXL',115:'Geely Atlas Pro',116:'Tank 300',117:'Hyundai Staria',120:'Toyota Land Cruiser 200'})
groups.update({122:'Jaecoo J7',123:'Jaecoo J8',124:'Jaecoo J5',125:'Jetour T2',126:'Tank 500',127:'Hongqi HS5',128:'Hongqi HS7',129:'Kia Sorento'})
bad='103_08 103_23 125_01 125_06 126_09 126_14 126_15 126_23 126_26 127_07 127_14 127_18 127_27 129_01 129_08 129_13 129_16 129_29 100_05 100_10 101_10 102_00 102_06 102_14 102_15 102_20 102_25 103_12 103_18 103_21 104_10 104_12 104_13 104_29 105_06 105_07 105_11 105_18 105_20 105_23 105_27 108_04 108_05 108_08 108_19 108_23 108_25 110_05 110_21 110_22 111_04 111_11 111_13 111_26 111_27 111_28 114_07 114_08 114_09 114_22 114_23 114_28 115_01 115_07 115_09 115_10 115_11 115_13 115_17 115_21 115_23 115_24 115_28 116_00 116_01 116_10 116_21 116_25 116_27 117_09 117_15 117_19 117_23 117_24 117_28 120_00 120_04 120_05 120_06 120_07 120_16 120_19 120_20 120_22 120_24 120_27 120_29 77_12 77_14 79_04 79_13 79_15 79_21 79_25 79_26 80_00 80_01 80_04 80_07 80_12 80_21 80_22 80_23 80_24 80_25 84_00 84_08 84_11 84_13 84_15 84_17 84_18 84_19 84_21 84_22 84_23 84_25 84_27 95_05 95_10 95_13 95_16 95_18 95_19 95_20 95_25 95_27 96_02 96_03 96_06 96_09 96_10 96_13 96_15 96_16 96_17 96_26 96_27 82_00 82_01 82_02 82_04 82_05 82_12 82_14 82_15 82_16 82_17 82_18 82_19 82_20 82_22 82_25 82_26 82_27 86_11 86_15 86_20 86_21 86_22 86_23 86_25 86_26 88_20 91_10 91_11 91_12 91_13 91_14 91_16 91_17 91_18 91_19 91_20 91_24 91_25 91_26 94_10 94_11 94_14 94_15 94_19 94_20 94_21 94_22 94_23 94_25 94_26 97_19 97_26 98_25 99_25 99_27 00_08 00_09 00_17 00_22 00_23 00_25 01_03 01_04 01_08 01_20 01_27 02_03 02_09 03_01 03_03 03_10 03_15 03_23 04_05 05_02 05_16 05_25 06_07 06_08 06_12 06_16 06_17 06_20 06_23 06_24 07_10 08_00 08_03 08_11 08_13 08_14 09_09 09_15 10_05 11_00 11_01 11_04 11_07 11_08 11_11 11_13 11_16 11_17 11_21 11_22 11_24 11_25 11_27 11_28 16_03 16_04 16_06 16_07 16_11 16_20 16_22 19_10 19_23 19_25 20_00 20_03 20_08 20_09 20_15 20_22 21_00 21_05 21_07 21_08 21_16 21_19 21_20 23_02 23_03 23_04 23_05 23_06 23_07 23_09 23_10 23_11 23_12 23_13 23_14 23_17 23_19 23_20 24_05 24_07 24_20 26_04 27_12 27_16 27_23 27_28 39_11 39_18 39_21 39_23 39_25 39_26 42_03 42_06 42_08 42_12 45_04 45_19 47_02 47_10 47_11 47_15 47_17 47_19 47_20 47_21 47_23 48_01 48_03 48_11 48_14 48_20 48_21 48_22 49_07 49_21 50_06 50_08 50_09 50_10 64_02 64_04 64_07 64_09 66_06 66_07 66_08 66_09 66_12 66_15 66_17 66_18 67_00 67_01 67_05 67_07 67_09 67_10 67_11 67_12 67_13 67_15 67_16 68_01 68_02 68_10 68_11 68_12 68_14 68_15 69_00 69_01 69_03 69_04 69_05 69_07 69_08 69_09 69_10 69_11 69_12 69_14 69_15 69_16'.split()
files=sorted(f for f in Path('vec').glob('*.npz') if Path('aug6',f.stem+'.npy').exists()); rows=[]
for f in files:
 g=int(f.stem.split("_")[0])
 if g in groups and f.stem not in bad:
  a=np.load(f);v=a['y'];m=a['m'];v=v/(np.linalg.norm(v)+1e-8);m=m/(np.linalg.norm(m)+1e-8)
  rows.append((f.stem,groups[g],v,m))
for f in files:
 g=int(f.stem.split("_")[0])
 if g in (25,29,32,34,14,61,92,118):
  a=np.load(f);v=a['y'];m=a['m'];v=v/(np.linalg.norm(v)+1e-8);m=m/(np.linalg.norm(m)+1e-8)
  rows.append((f.stem,'__other__',v,m))
counts=collections.Counter(a[1] for a in rows)
names=sorted(n for n,v in counts.items() if v>=10 or (n=='Jaecoo J5' and v>=8))
rows=[r for r in rows if r[1] in names]
# Visually near-identical views stay together across the split.
parent=list(range(len(rows)))
def root(i):
 while parent[i]!=i:parent[i]=parent[parent[i]];i=parent[i]
 return i
M=np.array([r[3] for r in rows]);S=M@M.T
for i in range(len(rows)):
 for j in np.where(S[i,:i]>.94)[0]:
  if rows[i][1]==rows[j][1]:parent[root(i)]=root(j)
import hashlib
def test(i):
 return int(hashlib.sha256(rows[root(i)][0].encode()).hexdigest()[:8],16)%5==0
baseline=json.load(open('split4.json'))
old_val=set(baseline['validation']);old_train=set(baseline['train'])
validation_roots={root(i) for i,r in enumerate(rows) if r[0] in old_val}
old_roots={root(i) for i,r in enumerate(rows) if r[0] in old_train}
validation_roots.update(root(i) for i in range(len(rows)) if root(i) not in old_roots and test(i))
for name in names:
 indices=[i for i,r in enumerate(rows) if r[1]==name]
 if not any(root(i) in validation_roots for i in indices) and len({root(i) for i in indices})>=2:
  smallest=min({root(i) for i in indices},key=lambda p: sum(root(i)==p for i in indices))
  validation_roots.add(smallest)
train=np.array([i for i in range(len(rows)) if root(i) not in validation_roots])
val=np.array([i for i in range(len(rows)) if root(i) in validation_roots])
X=np.array([r[2] for r in rows],np.float64);Y=np.eye(len(names))[[names.index(r[1]) for r in rows]]

old=np.load('trained.npz')
old_names=list(old['names'])
feats=[]; clean_indices=[]; aug_indices=[]
for i,row in enumerate(rows):
 vals=np.load('aug6/'+row[0]+'.npy')
 vals/=np.maximum(np.linalg.norm(vals,axis=1,keepdims=True),1e-8)
 feats.append(vals)
aug=np.array(feats,dtype=np.float64)
target=np.argmax(Y,axis=1)
eye=np.eye(X.shape[1])
def report(ww,labels,data,truth,tag,indices,threshold=.65,margin=.18):
 estimates=data@ww
 order=np.argsort(estimates,axis=1)
 best=order[:,-1]; second=order[:,-2]
 ll=np.arange(len(data))
 approved=(estimates[ll,best]>=threshold)&(estimates[ll,best]-estimates[ll,second]>=margin)&(np.array(labels)[best]!='__other__')
 hits=approved&(np.array(labels)[best]==truth)
 print(tag,'pass',int(approved.sum()),'correct',int(hits.sum()),'total',len(data),'wrong',int(approved.sum()-hits.sum()),flush=True)
 return approved,hits
regular=X[train].T@X[train]+.05*eye
cross=X[train].T@Y[train]
altered=aug[train].reshape((-1,1280))
aug_cross=altered.T@Y[train].repeat(3,axis=0)
aug_gram=altered.T@altered
common=[i for i in val if rows[i][0] in old_val]
for factor in (0,.20,.45,.75):
 W=np.linalg.solve(regular+factor*aug_gram,cross+factor*aug_cross)
 print('train',len(train),'validation',len(val),'classes',len(names),'augment weight',factor)
 for tag,idx in [('All',val),('Common',common)]:
  labels=np.array([rows[i][1] for i in idx])
  if factor==0 and tag=='Common':
   report(old['weights'],old_names,X[idx],labels,'old clean',idx)
   report(old['weights'],old_names,aug[idx].reshape((-1,1280)),labels.repeat(3),'old altered',idx)
  report(W,names,X[idx],labels,tag+' clean',idx)
  report(W,names,aug[idx].reshape((-1,1280)),labels.repeat(3),tag+' altered',idx)
 np.savez('candidate6_'+str(factor)+'.npz',weights=W.astype('float32'),names=np.array(names))
print([(n,counts[n],sum(rows[i][1]==n for i in val)) for n in names])
