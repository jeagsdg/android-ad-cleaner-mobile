package app.clearscreen;

import java.util.Arrays;

/** Propose whole text runs in a bounded corner of an independently verified ad.
 * A coarse pass never grants a click. Both recognition heads, another frame
 * and the Android window and application checks still have to agree. */
final class ExitLocator {
    static final class Read {
        final String word;
        final int x,y,size;
        final float score;
        Read(String word,int x,int y,int size,float score){
            this.word=word;this.x=x;this.y=y;this.size=size;this.score=score;
        }
        boolean agrees(Read other){
            int tol=Math.max(2,Math.min(size,other==null?0:other.size)/5);
            return other!=null&&word.equals(other.word)&&Math.abs(other.x-x)<=tol&&Math.abs(other.y-y)<=tol
                    &&Math.abs(other.size-size)<=tol;
        }
        boolean explicit(){
            return word.equals("跳过广告")||word.equals("跳過廣告")||word.equals("跳过")
                    ||word.equals("跳過")||word.equals("skip")||word.equals("关闭广告")||word.equals("關閉廣告");
        }
    }
    private ExitLocator(){}
    private static int intensity(int rgb){
        return (77*(rgb>>16&255)+150*(rgb>>8&255)+29*(rgb&255))>>8;
    }
    // A gap between words must not turn "Skip in 3" into an isolated button.
    // A pill border adds one edge, whereas neighbouring glyphs have both sides.
    private static boolean moreText(byte[] edges,int w,int h,int a,int b,int top,int size){
        for(int side:new int[]{-1,1}){
            int rows=0;
            for(int y=Math.max(1,top-size/5);y<Math.min(h-1,top+size+size/5);y++){
                boolean prev=false;
                int count=0;
                for(int step=Math.max(2,size/6);step<=size*2;step++){
                    int x=(side<0?a:b)+side*step;
                    if(x<1||x>=w-1)break;
                    boolean ink=edges[y*w+x]!=0;
                    if(ink&&!prev)count++;
                    prev=ink;
                }
                if(count>=2&&++rows>=Math.max(2,size/5))return true;
            }
        }
        return false;
    }
    static Read find(ExitNetwork net,int[] px,int w,int h,int min,int max){
        if(px.length!=w*h||w<20||h<12||w>320||h>240||min<3||max<min)return null;
        byte[] edge=new byte[w*h];
        int[] busy=new int[h];
        for(int y=1;y<h-1;y++){
            int offset=y*w;
            for(int x=1;x<w-1;x++){
                int p=offset+x;
                if(Math.abs(intensity(px[p-1])-intensity(px[p+1]))<42)continue;
                edge[p]=1;
                if(edge[p-1]==0)busy[y]++;
            }
        }
        int[] strokes=new int[w];
        int probes=0;
        Read hit=null;
        for(int y=1;y<h-1;){
            if(busy[y]<4){y++;continue;}
            int top=y++,last=top;
            while(y<h-1&&y-last<=3){if(busy[y]>=4)last=y;y++;}
            int size=last-top+1;
            if(size<min*2/3||size>max*1.35)continue;
            Arrays.fill(strokes,0);
            for(int row=top;row<=last;row++){
                for(int x=1;x<w-1;x++)strokes[x]+=edge[row*w+x];
            }
            int threshold=Math.max(2,size/6);
            int gap=Math.max(4,size/2);
            for(int x=1;x<w-1;){
                if(strokes[x]<threshold){x++;continue;}
                int a=x++,b=a;
                while(x<w-1&&x-b<=gap){if(strokes[x]>=threshold)b=x;x++;}
                int span=b-a+1;
                if(span<size*1.15||span>size*5.9||span<13||moreText(edge,w,h,a,b,top,size))continue;
                if(++probes>5)return null;
                int x0=Math.max(0,a-size/2),y0=Math.max(0,top-size/2);
                int width=Math.min(w,b+1+size/2)-x0,height=Math.min(h,last+1+size/2)-y0;
                ExitNetwork.Detection d=net.detect(px,w,x0,y0,width,height);
                if(d==null||!d.accepted(false)||d.score<.999f)continue;
                int left=x0+Math.round((d.x-d.width*.5f)*width);
                int right=x0+Math.round((d.x+d.width*.5f)*width);
                // Reject matches which omit adjacent words or straddle a control edge.
                if(left>a+size*.32||right<b-size*.32||left<1||right>w-2)continue;
                Read next=new Read(d.text,x0+Math.round(d.x*width),y0+Math.round(d.y*height),Math.round(d.height*height),d.score);
                if(!next.explicit())continue;
                if(hit!=null&&!hit.agrees(next))return null;
                hit=next;
            }
        }
        return hit;
    }
}
