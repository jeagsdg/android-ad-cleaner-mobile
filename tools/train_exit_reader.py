"""Train the optional ClearScreen exit reader on synthetic interface crops only.

Example: python train_exit_reader.py --fonts regular.otf bold.otf --holdout medium.otf --out model
No customer screenshots are used. The model emits a word class, location and character sequence.
"""
import argparse
import base64
import hashlib
import json
import random
from pathlib import Path
from functools import lru_cache

import cv2
import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F
from PIL import Image, ImageDraw, ImageFont

WORDS = ("", "跳过", "跳過", "关闭", "關閉", "跳过广告", "跳過廣告", "关闭广告", "關閉廣告", "skip", "close", "×")
ALPHABET = "_跳过過关閉關闭广告廣skipcloe×"
BAD = ("跳过验证", "关闭付款", "关闭支付", "跳过登录", "跳过设置", "跳过广告设置", "跳过此步", "跳转", "跳过并登录",
       "跳过安装", "取消", "跳舞", "广告", "推广", "关掉", "跳到", "关闭保护", "开启", "隐私", "确认", "同意", "拒绝",
       "下一步", "返回", "确定", "支付", "领取", "下载", "安装", "关闭提醒", "关闭账号", "关闭会员", "支付关闭", "关闭通知",
       "s", "Skip in 3", "Shop", "Sign", "Skin", "Ship", "Score", "Stop", "Start", "SK1P", "Skim", "Close account",
       "Log in", "Get", "Buy", "Go", "Click", "Open", "Dismiss", "Skip trial", "Skip login", "NO", "OK", "VIP",
       "×2", "×5", "3×", "×10", "+", ">", "<", "●", "✓", "＝", "↗", "!", "1", "1s", "5秒", "3秒后可跳过",
       "X1","x2","x3","跳过本步","跳过本题","跳过认证","无法跳过","不可跳过","关闭窗口","关闭下载","关闭直播","关闭此页",
       "跳过引导","Close all","Skip step","SKIP IN 5","Share","Stop","sKIp?","X 5","x0","Next","exit","Verify","账户",
       "15秒后可跳过", "倒计时", "立即查看", "广告反馈", "跳过视频", "直接跳过此步骤", "关闭青少年模式", "马上体验")
H,W=32,72


@lru_cache(maxsize=2048)
def glyph(text,fontfile):
    face=ImageFont.truetype(str(fontfile),64)
    canvas=Image.new("L",(1024,150))
    ImageDraw.Draw(canvas).text((8,4),text,fill=255,font=face,anchor="lt")
    return np.array(canvas.crop(canvas.getbbox()))


def patch(rng, fonts, number):
    word=WORDS[number]
    bg=rng.randint(0,255)
    sign=1 if bg<128 else -1
    fg=int(np.clip(bg+sign*rng.randint(68,255),0,255))
    texture=rng.choice((0,0,0,10,12,18,22,28,40,58))
    nb=np.random.randint(-texture,texture+1,(rng.randint(2,8),rng.randint(3,16)),dtype=np.int16).astype('f')
    im=cv2.resize(nb,(W,H),interpolation=cv2.INTER_CUBIC)+bg
    r=rng.random()
    if r<.53:
        radius=rng.randint(2,14)
        x1,y1,x2,y2=rng.randint(-7,4),rng.randint(-4,3),W-rng.randint(-5,4),H-rng.randint(-5,3)
        mask=np.zeros((H,W),np.uint8)
        cv2.rectangle(mask,(x1+radius,y1),(x2-radius,y2),255,-1)
        cv2.rectangle(mask,(x1,y1+radius),(x2,y2-radius),255,-1)
        for x in (x1+radius,x2-radius):
            for y in (y1+radius,y2-radius): cv2.circle(mask,(x,y),radius,255,-1)
        im[mask==0]=rng.randint(0,255)
        if rng.random()<.32:
            edge=cv2.morphologyEx(mask,cv2.MORPH_GRADIENT,np.ones((2,2),np.uint8))
            im[edge!=0]=(fg+bg)*.5
    if not number:
        if rng.random()<.2:
            for _ in range(rng.randint(0,4)):
                cv2.line(im,(rng.randint(1,70),rng.randint(0,31)),(rng.randint(1,70),rng.randint(1,31)),fg,rng.randint(1,4))
            return im,(0,0,0,0)
        text=rng.choice(BAD)
    elif word=='skip': text=rng.choice(('Skip','skip','SKIP'))
    elif word=='close': text=rng.choice(('Close','close','CLOSE'))
    else:text=word
    if text=='×':
        original=np.zeros((64,64),np.uint8)
        weight=rng.randint(5,14)
        for a,b in [((5,5),(58,58)),((58,5),(5,58))]:cv2.line(original,a,b,255,weight,cv2.LINE_AA)
        if rng.random()<.28: cv2.circle(im,(W//2,H//2),rng.randint(12,15),fg,1)
    else: original=glyph(text,rng.choice(fonts))
    h=rng.randint(10,23)
    aspect=original.shape[1]/max(1,original.shape[0])
    w=min(W-4,max(9,round(h*aspect*rng.uniform(.72,1.35))))
    if text=='×':w=rng.randint(13,31)
    x=(W-w)//2+rng.randint(-min(9,(W-w)//2),min(9,(W-w)//2))
    y=(H-h)//2+rng.randint(-4,4)
    glyphs=cv2.resize(original,(w,h),interpolation=cv2.INTER_AREA).astype('f')*(1./255.)
    if rng.random()<.2:glyphs=cv2.GaussianBlur(glyphs,(3,3),rng.uniform(.4,.85))
    im[y:y+h,x:x+w]*=(1-glyphs)
    im[y:y+h,x:x+w]+=fg*glyphs
    if rng.random()<.22:im=cv2.GaussianBlur(im,(3,3),.58)
    return im,((x+w*.5)/W,(y+h*.5)/H,w/W,h/H)


def data(n,fonts,seed):
    rng=random.Random(seed)
    np.random.seed(seed)
    images=np.empty((n,H,W),np.float32)
    classes=torch.zeros(n,dtype=torch.long)
    chars=torch.zeros(n,6,dtype=torch.long)
    boxes=np.empty((n,4),np.float32)
    for i in range(n):
        idx=rng.randrange(1,len(WORDS)) if rng.random()<.64 else 0
        im,boxes[i]=patch(rng,fonts,idx)
        im+=np.random.randn(H,W).astype('f')*rng.uniform(0,10)
        images[i]=np.clip(im,0,255).round()
        classes[i]=idx
        for j,c in enumerate(WORDS[idx]):chars[i,j]=ALPHABET.index(c)
    x=torch.from_numpy(images)
    return ((x-x.mean((1,2),keepdim=True))/x.std((1,2),correction=0,keepdim=True).clamp_min(12)).unsqueeze(1),classes,torch.from_numpy(boxes),chars


class Reader(nn.Module):
    def __init__(self):
        super().__init__()
        stack=[]
        for a,b,s in ((1,12,2),(12,20,2),(20,32,(2,1)),(32,40,1),(40,40,1)):
            stack.extend([nn.Conv2d(a,b,3,stride=s,padding=1,bias=False),nn.BatchNorm2d(b),nn.ReLU()])
        self.stack=nn.Sequential(*stack)
        self.text=nn.Conv2d(40,len(ALPHABET),(4,1))
        self.predict=nn.Sequential(nn.Linear(40*2*6,64),nn.ReLU(),nn.Linear(64,len(WORDS)+4))

    def forward(self,x):
        features=self.stack(x)
        words=self.text(features).squeeze(2).permute(2,0,1)
        out=self.predict(F.avg_pool2d(features,(2,3)).flatten(1))
        return out[:,:len(WORDS)],out[:,len(WORDS):],words


def decode(logits):
    result=[]
    for row in logits.argmax(2).T.tolist():
        last=-1
        text=''
        for c in row:
            if c and c!=last:text+=ALPHABET[c]
            last=c
        result.append(text)
    return result


def evaluate(net,data,threshold=.94):
    net.eval()
    with torch.no_grad():
        x,labels,boxes,_=data
        out=[net(batch)for batch in x.split(128)]
        pred=torch.cat([y[0]for y in out]).softmax(1)
        bbox=torch.cat([y[1]for y in out])
        caption=decode(torch.cat([y[2]for y in out],dim=1))
        prob,cls=pred.max(dim=1)
        detected=torch.tensor([a==WORDS[b] for a,b in zip(caption,cls.tolist())])&(prob>=threshold)&(cls>0)
        ok=detected & (cls==labels)
        return dict(total=len(labels),positives=int((labels>0).sum()),hits=int(ok.sum()),
                    incorrect=int((detected & (cls!=labels)).sum()),negativeHits=int((detected & (labels==0)).sum()),
                    classification=round((cls==labels).float().mean().item(),5),
                    boxError=round(torch.abs(bbox[ok]-boxes[ok]).mean().item(),4) if ok.any() else 0,
                    matched={WORDS[i]:[int((ok&(labels==i)).sum()),int((labels==i).sum())]for i in range(1,len(WORDS))})


def export(net,path,metadata):
    net.eval()
    raw=bytearray(b'JPV2')
    layers=[torch.nn.utils.fuse_conv_bn_eval(net.stack[i],net.stack[i+1])for i in range(0,15,3)]
    for layer in layers+[net.text,net.predict[0],net.predict[2]]:
        for tensor in [layer.weight,layer.bias]:
            raw+=tensor.detach().cpu().numpy().astype('<f4').tobytes()
    payload={'schema':2,'width':W,'height':H,'words':WORDS,'alphabet':ALPHABET,'parameters':base64.b64encode(raw).decode()}
    blob=(json.dumps(payload,separators=(',',':'),ensure_ascii=False)+'\n').encode()
    (path/'exit-vision-v2.json').write_bytes(blob)
    metadata.update(sha256=hashlib.sha256(blob).hexdigest(),bytes=len(blob),parameters=(len(raw)-4)//4)
    (path/'metrics.json').write_text(json.dumps(metadata,ensure_ascii=False,indent=2),'utf8')


def main():
    ap=argparse.ArgumentParser()
    ap.add_argument('--fonts',nargs='+',required=True)
    ap.add_argument('--holdout',nargs='+',required=True)
    ap.add_argument('--out',type=Path,required=True)
    ap.add_argument('--samples',type=int,default=57000)
    ap.add_argument('--epochs',type=int,default=24)
    ap.add_argument('--threads',type=int,default=3)
    args=ap.parse_args()
    args.out.mkdir(exist_ok=True,parents=True)
    torch.manual_seed(4027);torch.set_num_threads(args.threads)
    cv2.setNumThreads(1)
    train=data(args.samples,args.fonts,113)
    validation=data(3500,args.holdout,117)
    print('data ready',len(train[0]),flush=True)
    net=Reader()
    opt=torch.optim.AdamW(net.parameters(),lr=.003,weight_decay=.001)
    sched=torch.optim.lr_scheduler.CosineAnnealingLR(opt,args.epochs,eta_min=.0003)
    best=-1
    for epoch in range(args.epochs):
        net.train()
        for ix in torch.randperm(len(train[0])).split(96):
            x,y,b,ctc=[s[ix]for s in train]
            cls,box,logits=net(x)
            good=y>0
            nll=F.ctc_loss(logits.log_softmax(dim=2),ctc,torch.full((len(ix),),18,dtype=torch.long),
                           (ctc!=0).sum(dim=1),zero_infinity=True,reduction='none')
            loss=F.cross_entropy(cls,y)+1.6*F.smooth_l1_loss(box[good],b[good],beta=.05)+.34*(nll*(.15+.85*good)).mean()
            opt.zero_grad(set_to_none=True)
            loss.backward()
            nn.utils.clip_grad_norm_(net.parameters(),4)
            opt.step()
        sched.step()
        result=evaluate(net,validation)
        print(epoch+1,'metrics',json.dumps(result,ensure_ascii=False),flush=True)
        quality=result['hits']-40*result['incorrect']
        if quality>best or epoch==0:
            best=quality
            export(net,args.out,dict(seed=4027,epoch=epoch+1,training=args.samples,validation=result))
            torch.save(net.state_dict(),args.out/'network.pt')
    net.load_state_dict(torch.load(args.out/'network.pt',weights_only=True))
    test=data(7000,args.holdout,221)
    report=json.loads((args.out/'metrics.json').read_bytes())
    report['test']=evaluate(net,test)
    export(net,args.out,report)
    print('test',report['test'],flush=True)


if __name__=='__main__':main()
