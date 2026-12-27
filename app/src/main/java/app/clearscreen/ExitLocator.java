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
        boolean explicit(){return isCaption(word);}
    }
    private static final int MAX_PROBES=5,MIN_EDGE=42;
    private static boolean isCaption(String word){
        return word.equals("跳过广告")||word.equals("跳過廣告")||word.equals("跳过")
                ||word.equals("跳過")||word.equals("skip")||word.equals("关闭广告")||word.equals("關閉廣告");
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
                byte prev=0;
                int count=0;
                for(int step=Math.max(2,size/6);step<=size*2;step++){
                    int x=(side<0?a:b)+side*step;
                    if(x<1||x>=w-1)break;
                    byte ink=edges[y*w+x];
                    if(ink!=0&&ink!=prev)count++;
                    prev=ink;
                }
                if(count>=2&&++rows>=Math.max(2,size/5))return true;
            }
        }
        return false;
    }
    // The classifier can label an entire "3 Skip" run as "skip". Check the
    // original run, not the model's predicted box. A digit adds a column
    // group to the four Latin letters, or extra width to square Han glyphs.
    private static boolean fitsWord(String word,int[] px,int w,int h,int a,int b,int top,int size){
        int span=b-a+1;
        boolean latin="skip".equals(word);
        // The sparse top and bottom of two Han glyphs can understate their height.
        if(word.length()==2)return span<=2*size+size/3;
        if(!latin&&span>4*size+size/4)return false;
        int from=Math.max(0,top-size/5),to=Math.min(h,top+size+size/5);
        int[] contrast=new int[span];
        int peak=0;
        for(int x=a;x<=b;x++){
            int low=255,high=0;
            for(int y=from;y<to;y++){
                int value=intensity(px[y*w+x]);
                low=Math.min(low,value);
                high=Math.max(high,value);
            }
            contrast[x-a]=high-low;
            peak=Math.max(peak,high-low);
        }
        // Raise the cut for Latin text to separate antialiased letters in bold fonts.
        int threshold=Math.max(MIN_EDGE,latin?(2*peak+2)/3:(peak+1)/2);
        int groups=0,last=-2;
        for(int x=0;x<span;x++){
            if(contrast[x]<threshold)continue;
            if(x>last+1){
                // A leading numeral leaves an extra gap inside the first character cell.
                if(!latin&&last>=0&&x<span/5&&x-last-1>size/6)return false;
                groups++;
            }
            last=x;
        }
        return !latin||groups==4;
    }
    static Read find(ExitNetwork net,int[] px,int w,int h,int min,int max){
        if(px.length!=w*h||w<20||h<12||w>320||h>240||min<3||max<min)return null;
        byte[] edge=new byte[w*h];
        int[] busy=new int[h];
        for(int y=1;y<h-1;y++){
            int offset=y*w;
            for(int x=1;x<w-1;x++){
                int p=offset+x;
                int gradient=intensity(px[p-1])-intensity(px[p+1]);
                if(Math.abs(gradient)<MIN_EDGE)continue;
                // A narrow numeral may have touching light and dark edges.
                edge[p]=(byte)(gradient>0?1:-1);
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
                for(int x=1;x<w-1;x++)if(edge[row*w+x]!=0)strokes[x]++;
            }
            int threshold=Math.max(2,size/6);
            int gap=Math.max(4,size/2);
            for(int x=1;x<w-1;){
                if(strokes[x]<threshold){x++;continue;}
                int a=x++,b=a;
                while(x<w-1&&x-b<=gap){if(strokes[x]>=threshold)b=x;x++;}
                int span=b-a+1;
                if(span<size*1.15||span>size*5.9||span<13)continue;
                boolean joined=moreText(edge,w,h,a,b,top,size);
                if(joined){
                    // A wide horizontal in 广 can split a four-character label.
                    if(span>3*size)continue;
                    while(x<w-1&&x-b<=size){if(strokes[x]>=threshold)b=x;x++;}
                    if(b-a+1<3*size||b-a+1>5*size||moreText(edge,w,h,a,b,top,size))continue;
                }
                String word=null;
                // Share the original per-corner budget across all runs and padding retries.
                for(int attempt=0;attempt<MAX_PROBES;attempt++){
                    if(++probes>MAX_PROBES)return null;
                    // A lowercase p can extend below the rows with four or more strokes.
                    boolean descender=attempt==MAX_PROBES-1&&"skip".equals(word);
                    int pad=descender?size/3:size/(attempt+2);
                    int x0=Math.max(0,a-pad),y0=Math.max(0,top-pad);
                    int width=Math.min(w,b+1+pad)-x0;
                    int height=Math.min(h,last+1+pad+(descender?pad:0))-y0;
                    ExitNetwork.Detection d=net.detect(px,w,x0,y0,width,height);
                    if(d==null||!isCaption(d.text)||d.score<.90f)break;
                    if(word==null){
                        word=d.text;
                        if(joined&&(word.length()!=4||word.equals("skip")))break;
                        if(!fitsWord(word,px,w,h,a,b,top,size))break;
                    }else if(!word.equals(d.text))break;
                    // Retry only the padding. Both heads must still accept the entire caption.
                    if(!d.accepted(false)||d.score<.999f){
                        if(probes==MAX_PROBES)break;
                        continue;
                    }
                    int left=x0+Math.round((d.x-d.width*.5f)*width);
                    int right=x0+Math.round((d.x+d.width*.5f)*width);
                    // Reject matches which omit adjacent words or straddle a control edge.
                    if(left>a+size*.32||right<b-size*.32||left<1||right>w-2)break;
                    Read next=new Read(d.text,x0+Math.round(d.x*width),y0+Math.round(d.y*height),Math.round(d.height*height),d.score);
                    if(hit!=null&&!hit.agrees(next))return null;
                    hit=next;
                    break;
                }
            }
        }
        return hit;
    }
}
