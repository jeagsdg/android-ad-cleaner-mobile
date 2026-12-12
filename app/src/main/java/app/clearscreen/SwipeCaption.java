package app.clearscreen;

import java.util.ArrayList;
import java.util.List;

/** Strict recognition of a small vocabulary of light-on-dark, single-line
 * video instructions. No character decoding, free text or captured images
 * leave the caller. 0 = unknown, -1 = wait, positive = exact ready phrase. */
final class SwipeCaption {
    static final int WAIT=-1;
    private static final String[] PHRASES={"上滑继续观看","上滑继续观看短剧","可继续上滑观看","继续上滑观看",
            "向上滑动跳过广告","上滑跳过广告","上划继续看视频","上滑继续看视频","上滑跳过","可上滑继续观看"};
    interface Font { Ink draw(String text); }
    private final List<float[]> shapes=new ArrayList<>();
    private final float[] lock;
    SwipeCaption(Font font){
        for(String phrase:PHRASES)shapes.add(font.draw(phrase).features(phrase.length()));
        lock=font.draw("后可继续上滑观看").features(8);
    }
    int read(int[] argb,int width,int height) {
        if(width<60||height<14||width>1800||height>500||argb.length!=width*height)return 0;
        Ink ink=new Ink(argb,width,height);
        if(ink.h<11||ink.h>height*.94||ink.w>width-4||ink.w<ink.h*3.65)return 0;
        // A suffix of a lock sentence is never itself an allowed exit.
        if(ink.w>ink.h*9.1&&ink.w<ink.h*15){
            int left=ink.left+ink.w-Math.round(ink.h*8.45f);
            int gap=ink.nearBlank(left,Math.round(ink.h*.47f));
            if(gap>ink.left&&score(ink.features(8,gap),lock)>.59)return WAIT;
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
            pixels=data;stride=width;
            int l=width,r=-1,t=height,b=-1;
            for(int y=0,i=0;y<height;y++)for(int x=0;x<width;x++,i++){
                if(!white(data[i]))continue;
                l=Math.min(x,l);r=Math.max(x,r);t=Math.min(y,t);b=Math.max(y,b);
            }
            left=l;top=t;w=r-l+1;h=b-t+1;
        }
        int nearBlank(int x,int range){
            for(int i=0;i<=range;i++){
                if(blank(x-i))return x-i+1;
                if(blank(x+i))return x+i+1;
            }
            return -1;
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
