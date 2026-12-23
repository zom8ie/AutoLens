import numpy as np
from session_update import update

base=np.zeros((3,3),dtype=np.float32)
replay=np.eye(3)
x=np.array([[1.,0.,0.],[.9,.1,0.],[0.,1.,0.]])
labels=np.array([0,0,1])
groups=np.array(['one','one','two'])
a=update(base,replay,x,labels,groups)
assert a.shape==base.shape and a[0,0]>0 and a[1,1]>0
assert np.array_equal(a[:,2],base[:,2])
try:
    update(base,replay,x,np.array([0,1,1]),groups)
    raise AssertionError('Один автомобиль с разными метками принят')
except ValueError:
    pass
print('Дообучение: 3 проверки')
