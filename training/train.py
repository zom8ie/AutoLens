from features import *
import collections
groups={0:'Haval Jolion',1:'Geely Coolray / Belgee X50',54:'Geely Coolray / Belgee X50',2:'Haval F7',3:'Chery Tiggo 7 Pro',4:'Lada XRAY',5:'Lada Largus',6:'УАЗ Патриот',7:'Škoda Yeti',8:'Hyundai Solaris',9:'Hyundai Solaris',10:'Volkswagen Polo седан',11:'Lada Vesta',35:'Lada Vesta',58:'Lada Vesta',16:'Lada Granta',57:'Lada Granta',19:'Li L9',20:'Renault Duster',28:'Renault Duster',21:'Geely Monjaro',23:'Renault Logan',45:'Renault Logan',24:'Chevrolet Niva',26:'Renault Kaptur',27:'Kia Rio',56:'Kia Rio',36:'Renault Sandero',39:'Lada 2107',41:'Lada Priora',66:'Lada Priora',67:'Lada Priora',42:'Lada Kalina',68:'Lada Kalina',69:'Lada Kalina',70:'Lada Kalina',71:'Lada Kalina',72:'Lada Kalina',47:'Hyundai Creta',48:'Ford Focus',63:'Ford Focus',49:'Chevrolet Lacetti',50:'Daewoo Nexia',51:'Lada Iskra',52:'Tenet T7',53:'Tenet T4',59:'Lada Niva Travel',60:'Lada Niva Legend',62:'Москвич 3',64:'Lada 2114',73:'Lada 2115',74:'Lada 2109',76:'Lada 2106'}
groups.update({12:'Kia Sportage',13:'Nissan Qashqai',14:'Volkswagen Tiguan',17:'Škoda Octavia',31:'Volkswagen Passat',38:'Hyundai Tucson',61:'Škoda Rapid',77:'Toyota Corolla',79:'Kia Ceed',80:'Kia Ceed',82:'Volkswagen Passat',83:'Ford Focus',84:'Chevrolet Cruze',86:'Škoda Octavia',87:'Škoda Rapid',88:'Nissan Qashqai',91:'Hyundai Tucson',94:'Hyundai Solaris',95:'Lada 2112',96:'Lada 2110',97:'Lada 2114',98:'Lada 2115',99:'Lada 2109'})
bad='77_12 77_14 79_04 79_13 79_15 79_21 79_25 79_26 80_00 80_01 80_04 80_07 80_12 80_21 80_22 80_23 80_24 80_25 84_00 84_08 84_11 84_13 84_15 84_17 84_18 84_19 84_21 84_22 84_23 84_25 84_27 95_05 95_10 95_13 95_16 95_18 95_19 95_20 95_25 95_27 96_02 96_03 96_06 96_09 96_10 96_13 96_15 96_16 96_17 96_26 96_27 82_00 82_01 82_02 82_04 82_05 82_12 82_14 82_15 82_16 82_17 82_18 82_19 82_20 82_22 82_25 82_26 82_27 86_11 86_15 86_20 86_21 86_22 86_23 86_25 86_26 88_20 91_10 91_11 91_12 91_13 91_14 91_16 91_17 91_18 91_19 91_20 91_24 91_25 91_26 94_10 94_11 94_14 94_15 94_19 94_20 94_21 94_22 94_23 94_25 94_26 97_19 97_26 98_25 99_25 99_27 00_08 00_09 00_17 00_22 00_23 00_25 01_03 01_04 01_08 01_20 01_27 02_03 02_09 03_01 03_03 03_10 03_15 03_23 04_05 05_02 05_16 05_25 06_07 06_08 06_12 06_16 06_17 06_20 06_23 06_24 07_10 08_00 08_03 08_11 08_13 08_14 09_09 09_15 10_05 11_00 11_01 11_04 11_07 11_08 11_11 11_13 11_16 11_17 11_21 11_22 11_24 11_25 11_27 11_28 16_03 16_04 16_06 16_07 16_11 16_20 16_22 19_10 19_23 19_25 20_00 20_03 20_08 20_09 20_15 20_22 21_00 21_05 21_07 21_08 21_16 21_19 21_20 23_02 23_03 23_04 23_05 23_06 23_07 23_09 23_10 23_11 23_12 23_13 23_14 23_17 23_19 23_20 24_05 24_07 24_20 26_04 27_12 27_16 27_23 27_28 39_11 39_18 39_21 39_23 39_25 39_26 42_03 42_06 42_08 42_12 45_04 45_19 47_02 47_10 47_11 47_15 47_17 47_19 47_20 47_21 47_23 48_01 48_03 48_11 48_14 48_20 48_21 48_22 49_07 49_21 50_06 50_08 50_09 50_10 64_02 64_04 64_07 64_09 66_06 66_07 66_08 66_09 66_12 66_15 66_17 66_18 67_00 67_01 67_05 67_07 67_09 67_10 67_11 67_12 67_13 67_15 67_16 68_01 68_02 68_10 68_11 68_12 68_14 68_15 69_00 69_01 69_03 69_04 69_05 69_07 69_08 69_09 69_10 69_11 69_12 69_14 69_15 69_16'.split()
files=sorted(Path('vec').glob('*.npz')); rows=[]
for f in files:
 g=int(f.stem[:2])
 if g in groups and f.stem not in bad:
  a=np.load(f);v=a['y'];m=a['m'];v=v/(np.linalg.norm(v)+1e-8);m=m/(np.linalg.norm(m)+1e-8)
  rows.append((f.stem,groups[g],v,m))
for f in files:
 g=int(f.stem[:2])
 if g in (25,29,32,34):
  a=np.load(f);v=a['y'];m=a['m'];v=v/(np.linalg.norm(v)+1e-8);m=m/(np.linalg.norm(m)+1e-8)
  rows.append((f.stem,'__other__',v,m))
counts=collections.Counter(a[1] for a in rows)
names=sorted(n for n,v in counts.items() if v>=10)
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
train=np.array([i for i in range(len(rows)) if not test(i)])
val=np.array([i for i in range(len(rows)) if test(i)])
X=np.array([r[2] for r in rows],np.float64);Y=np.eye(len(names))[[names.index(r[1]) for r in rows]]
W=np.linalg.solve(X[train]@X[train].T+np.eye(len(train))*.05,Y[train]);W=X[train].T@W
scores=X@W;pred=scores.argmax(1);actual=Y.argmax(1)
print('train',len(train),'validation',len(val),'classes',len(names),'correct',sum(pred[val]==actual[val]),'/',len(val))
for threshold in [.2,.25,.3,.35,.4,.45,.5]:
 v=val[scores[val,pred[val]]>=threshold]
 print(threshold,'accepted',len(v),'correct',sum(pred[v]==actual[v]),'wrong',len(v)-sum(pred[v]==actual[v]))
for i,n in enumerate(names):
 v=val[actual[val]==i];print(n,counts[n],len(v),sum(pred[v]==i))
np.savez('trained.npz',weights=W.astype('float32'),names=np.array(names))
