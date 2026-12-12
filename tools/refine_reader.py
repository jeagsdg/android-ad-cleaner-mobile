"""Continue training the local exit network with visually similar non-actions."""
import train_exit_reader as recipe
from train_exit_reader import *

CONFUSERS = ("跳到","跳至","跳转","跳转到","跳起","跳跃","跳步","快进","跳远","跳動","跳開","跳跑","闪过","飞过","滑过","返回",
             "关闭付款","关闭保护","跳至广告","登录","退出","關掉","关闭订单","开关","开户","关机","关门","开启","打开","關注","订阅",
             "關閉付款","按住","暂不","跳過付款","跳过验证","跳過驗證","下一页","跳过引导","跳過設定",
             "Skim","Slip","Skin","Slip","Ship","SKIN","SK1P","Ski","Skype","Stop","Skip in 3","Skip login",
             "×5","x2","x10","skip in 5","Skips","Skid","Skip trial","跳过本题","跳过此步","跳过登录")

def train():
    ap=argparse.ArgumentParser()
    ap.add_argument('--fonts',nargs='+',required=True)
    ap.add_argument('--holdout',nargs='+',required=True)
    ap.add_argument('--out',type=Path,required=True)
    ap.add_argument('--base',type=Path,required=True)
    ap.add_argument('--threads',default=3,type=int)
    args=ap.parse_args()
    torch.manual_seed(6409);torch.set_num_threads(args.threads);cv2.setNumThreads(1)
    args.out.mkdir(exist_ok=True,parents=True)
    recipe.BAD=BAD+CONFUSERS*3
    net=Reader();net.load_state_dict(torch.load(args.base,weights_only=True))
    fit=data(46080,args.fonts,11442)
    checks=data(6800,args.holdout,4288)
    opt=torch.optim.AdamW(net.parameters(),lr=.00085,weight_decay=.001)
    steps=7
    sched=torch.optim.lr_scheduler.CosineAnnealingLR(opt,steps,eta_min=.00012)
    best=-100000
    for epoch in range(steps):
        net.train()
        for ix in torch.randperm(len(fit[0])).split(96):
            x,y,b,ctc=[s[ix]for s in fit]
            cls,box,logits=net(x)
            good=y>0
            nll=F.ctc_loss(logits.log_softmax(dim=2),ctc,torch.full((len(ix),),18,dtype=torch.long),
                           (ctc!=0).sum(dim=1),zero_infinity=True,reduction='none')
            loss=F.cross_entropy(cls,y)+1.6*F.smooth_l1_loss(box[good],b[good],beta=.05)+.34*(nll*(.3+.7*good)).mean()
            opt.zero_grad(set_to_none=True);loss.backward()
            nn.utils.clip_grad_norm_(net.parameters(),4);opt.step()
        sched.step()
        v=evaluate(net,checks,.995)
        print(epoch+1,v,flush=True)
        quality=v['hits']-120*v['incorrect']
        if quality>best:
            best=quality
            export(net,args.out,dict(seed=6409,epoch=epoch+1,training=len(fit[0]),validation=v))
            torch.save(net.state_dict(),args.out/'network.pt')
    net.load_state_dict(torch.load(args.out/'network.pt',weights_only=True))
    test=data(12000,args.holdout,9161)
    report=json.loads((args.out/'metrics.json').read_bytes())
    report['test']=evaluate(net,test,.995)
    export(net,args.out,report)
    print('test',report['test'],flush=True)
if __name__=='__main__':train()
