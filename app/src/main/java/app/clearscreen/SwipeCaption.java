package app.clearscreen;

import java.util.ArrayList;
import java.util.List;

/** Strict recognition of a small vocabulary of light-on-dark, single-line
 * video instructions. No character decoding, free text or captured images
 * leave the caller. Only positive values denote a ready phrase. A negative
 * result keeps the card locked, even if a counter can no longer be read. */
final class SwipeCaption {
    static final int WAIT=-1;
    private static final String[] PHRASES={"上滑继续观看","上滑继续观看短剧","可继续上滑观看","继续上滑观看",
            "向上滑动跳过广告","上滑跳过广告","上划继续看视频","上滑继续看视频","上滑跳过","可上滑继续观看",
            "上滑继续看","上滑继续播放","上滑继续播放视频","上滑继续观看视频","上滑继续看短剧",
            "向上滑动继续观看","上滑即可继续观看","可上滑跳过广告","上滑看下一集","上滑跳过此广告",
            "继续上滑看视频","可继续上滑看视频","上滑继续觀看","上滑繼續觀看"};
    interface Font { Ink draw(String text); }
    private final List<float[]> shapes=new ArrayList<>();
    private final float[][] locks;
    private final float[][] digits=new float[10][];
    private final float[] unit;
    SwipeCaption(Font font){
        for(String phrase:PHRASES)shapes.add(font.draw(phrase).features(phrase.length()));
        locks=new float[][]{font.draw("后可继续上滑观看").features(8),
                font.draw("后可上滑继续观看").features(8),font.draw("后可上滑跳过广告").features(8)};
        for(int i=0;i<digits.length;i++)digits[i]=font.draw(String.valueOf(i)).features(1);
        unit=font.draw("s").features(1);
    }
    int read(int[] argb,int width,int height) {
        if(width<60||height<14||width>1800||height>500||argb.length!=width*height)return 0;
        Ink ink=new Ink(argb,width,height);
        if(ink.h<11||ink.h>height*.94||ink.w>width-4||ink.w<ink.h*3.65)return 0;
        // A suffix of a lock sentence is never itself an allowed exit.
        if(ink.w>ink.h*9.1&&ink.w<ink.h*15){
            int left=ink.left+ink.w-Math.round(ink.h*8.45f);
            int range=Math.round(ink.h*1.08f);
            for(int delta=0;delta<=range;delta++){
                if(locked(ink,left-delta))return WAIT-counter(ink,left-delta);
                if(delta>0&&locked(ink,left+delta))return WAIT-counter(ink,left+delta);
            }
        }
        double best=0;int id=0;
        for(int i=0;i<PHRASES.length;i++){
            int count=PHRASES[i].length();
            float ratio=ink.w/(float)(ink.h*count);
            if(ratio<.91f||ratio>1.22f)continue;
            double value=score(ink.features(count),shapes.get(i));
            if(value>best){best=value;id=i+1;}
        }
        if(best<.76)return 0;
        // A high average over a shared prefix must not redeem a different
        // last word such as “下载” in place of “观看”.
        int count=PHRASES[id-1].length();
        float[] mask=ink.features(count),expected=shapes.get(id-1);
        for(int i=0;i<count;i++){
            double aa=0,bb=0,ab=0;
            for(int row=0;row<10;row++)for(int col=1;col<8;col++){
                int k=(row*count+i)*9+col;
                aa+=mask[k]*mask[k];bb+=expected[k]*expected[k];ab+=mask[k]*expected[k];
            }
            if(ab<=.48*Math.sqrt(aa*bb))return 0;
        }
        return id;
    }
    private boolean locked(Ink line,int start){
        if(start-line.left<line.h*.65f||!line.blank(start-1)||line.blank(start))return false;
        float[] suffix=line.features(8,start);
        for(float[] lock:locks)if(score(suffix,lock)>.59)return true;
        return false;
    }
    // Read at most two separate digits only before an identified lock suffix.
    // Their sole purpose is to conserve power while deciding when to look again.
    private int counter(Ink line,int end){
        int from=line.left,value=0;
        for(int i=0;i<2;i++){
            int to=from;
            while(to<end&&!line.blank(to))to++;
            if(to==end)break;
            Ink glyph=new Ink(line.pixels,line.stride,line.top+line.h,from,to);
            if(glyph.h<line.h*.62f||glyph.w>line.h*.79f)break;
            float[] mask=glyph.features(1);
            double best=Math.max(.56,score(mask,unit));int digit=-1;
            for(int d=0;d<digits.length;d++){
                double similarity=score(mask,digits[d]);
                if(similarity>best){best=similarity;digit=d;}
            }
            // Some fonts draw 1 as a single narrow stem without a baseline.
            if(glyph.w<glyph.h*.45f)digit=1;
            if(digit<0)break;
            value=10*value+digit;
            from=to;
            while(from<end&&line.blank(from))from++;
        }
        return value;
    }

    /** The screen must make progress. A stuck or noisy lock cannot keep
     * capturing frames by repeating the same number or alternating two values. */
    static final class Watch {
        private long until,lastAt;
        private int last,previous,lowest;
        void start(long now){
            until=now+6500;lastAt=0;last=previous=lowest=0;
        }
        boolean active(long now){return now<until;}
        boolean update(int value,long now){
            if(!active(now))return false;
            if(value<WAIT){
                int seconds=WAIT-value;
                // Reject an implausible single-frame drop (e.g. missing the
                // second digit of 15). It must not stop the real 14, 13, … run.
                if(previous>seconds&&previous-seconds<=5&&(lowest==0||seconds<lowest)){
                    until=Math.max(until,now+5500);
                    lowest=seconds;
                }
                previous=seconds;
            }
            boolean ready=value>0&&value==last&&now-lastAt>=300&&now-lastAt<1550;
            last=value;lastAt=now;
            return ready;
        }
        int interval(){
            if(last<=WAIT-7)return 1930;
            if(last<=WAIT-4)return 1080;
            return last==0&&lastAt>0?915:535;
        }
    }
    private static double score(float[] a,float[] b){
        double aa=0,ab=0,bb=0;
        for(int i=0;i<a.length;i++){aa+=a[i]*a[i];ab+=a[i]*b[i];bb+=b[i]*b[i];}
        return aa==0||bb==0?0:ab/Math.sqrt(aa*bb);
    }
    static final class Ink {
        private final int[] pixels;
        private final int stride,left,top,w,h;
        private static boolean white(int c){return ((c>>16)&255)>156&&((c>>8)&255)>156&&(c&255)>156;}
        Ink(int[] data,int width,int height){
            this(data,width,height,0,width);
        }
        private Ink(int[] data,int width,int height,int start,int end){
            pixels=data;stride=width;
            int l=width,r=-1,t=height,b=-1;
            for(int y=0;y<height;y++)for(int x=start;x<end;x++){
                if(!white(data[y*width+x]))continue;
                l=Math.min(x,l);r=Math.max(x,r);t=Math.min(y,t);b=Math.max(y,b);
            }
            left=l;top=t;w=r-l+1;h=b-t+1;
        }
        private boolean blank(int x){
            if(x<=left||x>=left+w-1)return false;
            for(int y=top;y<top+h;y++)if(white(pixels[y*stride+x]))return false;
            return true;
        }
        float[] features(int count){return features(count,left);}
        float[] features(int count,int start){
            int last=left+w;
            while(start<last&&blank(start))start++;
            final int dw=count*9,dh=10;
            float[] cells=new float[dw*dh];
            if(last<=start||h<=0)return cells;
            for(int y=0;y<h;y++)for(int x=start;x<last;x++){
                if(!white(pixels[(top+y)*stride+x]))continue;
                float u=(x-start+.5f)*dw/(last-start)-.5f,v=(y+.5f)*dh/h-.5f;
                int x0=(int)Math.floor(u),y0=(int)Math.floor(v);
                float fx=u-x0,fy=v-y0;
                for(int j=0;j<=1;j++)for(int i=0;i<=1;i++){
                    int a=x0+i,b=y0+j;
                    if(a>=0&&a<dw&&b>=0&&b<dh)cells[b*dw+a]+=(i==0?1-fx:fx)*(j==0?1-fy:fy);
                }
            }
            float mean=0;for(float x:cells)mean+=x;mean/=cells.length;
            for(int i=0;i<cells.length;i++)cells[i]-=mean;
            return cells;
        }
    }
}
