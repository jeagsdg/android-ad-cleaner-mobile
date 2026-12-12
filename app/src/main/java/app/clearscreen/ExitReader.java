package app.clearscreen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small offline word matcher. Input is a bounded luminance crop, never a full screen. */
final class ExitReader {
    static final String PATH="0-update/exit-vision-v1.json";
    static final int LIMIT=ExitNetwork.LIMIT;
    private static final String PIN="258ba61b5822b0619f355fef4ec2ad0aecb4637853e9d16f404895793c60d841";
    private static final int WIDTH=20, HEIGHT=10, AREA=WIDTH*HEIGHT;
    static final class Result {
        final String word;
        final float strength;
        final int x,y,size;
        Result(String word,float score,int x,int y,int size){
            this.word=word;this.strength=score;this.x=x;this.y=y;this.size=size;
        }
        boolean readable(){return strength>=0.62f;}
        boolean independent(int[] pixels,int width,int height){
            // A substring such as “关闭” in “关闭付款” is not an exit label. Its
            // center moves by a whole glyph. Check for adjacent ink as well.
            if(size<HEIGHT||strength<("Skip".equals(word)?.92f:.74f)
                    ||Math.abs(x-width/2)>size/4||Math.abs(y-height/2)>size/4)return false;
            for(int side:new int[]{-1,1}){
                int start=x+side*(size+Math.max(1,size/12));
                int end=x+side*(size+size/2);
                int ink=0,rows=0;
                for(int j=Math.max(0,y-size/3);j<Math.min(height,y+size/3);j++){
                    int edges=0;
                    for(int i=start;i!=end&&i>=1&&i<width-1;i+=side){
                        int pos=j*width+i;
                        if(Math.abs((pixels[pos]>>8&255)-(pixels[pos+side]>>8&255))>42)edges++;
                    }
                    if(edges>=2)ink++;
                    rows++;
                }
                if(ink*3>rows)return false;
            }
            return true;
        }
    }
    private static final class Template {
        final String word;
        final float[] weights=new float[AREA];
        Template(String word,String hex){
            this.word=word;
            float mean=0;
            for(int i=0;i<AREA;i++)mean+=weights[i]=Integer.parseInt(hex.substring(i*2,i*2+2),16);
            mean/=AREA;
            double sq=0;
            for(int i=0;i<AREA;i++){weights[i]-=mean;sq+=weights[i]*weights[i];}
            double norm=Math.sqrt(sq);
            for(int i=0;i<AREA;i++)weights[i]/=norm;
        }
    }
    private final List<Template> words=new ArrayList<>();
    final ExitNetwork network;
    ExitReader(byte[] bytes)throws IOException{
        try {
            if(bytes.length>LIMIT)throw new IOException("识别包超出大小限制");
            String hash=pin(bytes);
            if(ExitNetwork.PIN.equals(hash)){
                String json=new String(bytes,StandardCharsets.UTF_8);
                String key="\"parameters\":\"";
                int start=json.indexOf(key)+key.length();
                network=new ExitNetwork(android.util.Base64.decode(
                        json.substring(start,json.indexOf('"',start)),android.util.Base64.NO_WRAP));
                return;
            }
            network=null;
            if(!hash.equals(PIN))throw new IOException("识别包不完整或校验不符");
            Matcher rows=Pattern.compile("\"word\":\"([^\"]{1,8})\",\"gray\":\"([0-9a-f]{400})\"")
                    .matcher(new String(bytes,StandardCharsets.UTF_8));
            while(rows.find())words.add(new Template(rows.group(1),rows.group(2)));
            if(words.size()!=8)throw new IOException("识别数据缺失");
        }catch(NoSuchAlgorithmException e){throw new IOException("无法读取识别包",e);}
    }
    private static String pin(byte[] bytes)throws NoSuchAlgorithmException{
        StringBuilder out=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes)){
            out.append(Character.forDigit((b>>4)&15,16));
            out.append(Character.forDigit(b&15,16));
        }
        return out.toString();
    }

    /** At most 256×144. All scales use the same 200 samples per caption. */
    Result read(int[] pixels,int width,int height,int minHeight,int maxHeight){
        if(network!=null){
            ExitNetwork.Detection d=network.detect(pixels,width,height);
            if(d==null||!d.accepted(false))return new Result("",0,0,0,0);
            return new Result(d.text,d.score,Math.round(width*d.x),Math.round(height*d.y),Math.round(height*d.height));
        }
        if(width>256||height>144||width<=0||height<=0||pixels.length!=width*height)
            throw new IllegalArgumentException("局部识别区域无效");
        int stride=width+1;
        int[] sums=new int[stride*(height+1)];
        for(int y=0;y<height;y++){
            int row=0;
            for(int x=0;x<width;x++){
                int argb=pixels[y*width+x];
                row+=((argb>>16&255)*77+(argb>>8&255)*150+(argb&255)*29)>>8;
                sums[(y+1)*stride+x+1]=sums[y*stride+x+1]+row;
            }
        }
        Result best=new Result("",0,0,0,0);
        int[] block=new int[AREA];
        for(int size=Math.max(HEIGHT,minHeight);size<=Math.min(maxHeight,Math.min(height,width/2));size+=Math.max(1,size/9)){
            if(Thread.currentThread().isInterrupted())return best;
            int sw=width*HEIGHT/size,sh=height*HEIGHT/size;
            int[] scaled=new int[sw*sh];
            for(int y=0;y<sh;y++){
                int y0=y*size/HEIGHT,y1=(y+1)*size/HEIGHT;
                for(int x=0;x<sw;x++){
                    int x0=x*size/HEIGHT,x1=(x+1)*size/HEIGHT;
                    scaled[y*sw+x]=(sums[y1*stride+x1]-sums[y1*stride+x0]-sums[y0*stride+x1]+sums[y0*stride+x0])/((x1-x0)*(y1-y0));
                }
            }
            for(int y=0;y<=sh-HEIGHT;y++)for(int x=0;x<=sw-WIDTH;x++){
                // Reject flat background and straight borders before measuring glyph similarity.
                int changes=0;
                for(int i=1;i<WIDTH;i++){
                    int k=(y+HEIGHT/2)*sw+x+i;
                    if(Math.abs(scaled[k]-scaled[k-1])>=19)changes++;
                }
                if(changes<4)continue;
                int sum=0,sq=0;
                for(int j=0;j<HEIGHT;j++)for(int i=0;i<WIDTH;i++){
                    int v=scaled[(y+j)*sw+x+i];
                    block[j*WIDTH+i]=v;sum+=v;sq+=v*v;
                }
                double energy=sq-sum*(double)sum/AREA;
                if(energy<AREA*16*16)continue;
                double length=Math.sqrt(energy);
                for(Template template:words){
                    float dot=0;
                    for(int i=0;i<AREA;i++)dot+=template.weights[i]*block[i];
                    float score=(float)(Math.abs(dot)/length);
                    if(score>best.strength)best=new Result(template.word,score,(x+10)*size/10,(y+5)*size/10,size);
                }
            }
        }
        if(best.strength>=.48f){
            // Coarse resampling steps can miss a single stroke at a small font.
            // Refine only the local peak, retaining the original confidence gate.
            int cx=best.x,cy=best.y,h=best.size;
            int radius=Math.max(1,h/16);
            for(int size=Math.max(HEIGHT,h-radius);size<=Math.min(maxHeight,h+radius);size++){
                for(int top=cy-size/2-radius;top<=cy-size/2+radius;top++){
                    for(int left=cx-size-radius;left<=cx-size+radius;left++){
                        if(top<0||left<0||top+size>height||left+2*size>width)continue;
                        int total=0,squares=0;
                        for(int y=0;y<HEIGHT;y++){
                            int y0=top+y*size/HEIGHT,y1=top+(y+1)*size/HEIGHT;
                            for(int x=0;x<WIDTH;x++){
                                int x0=left+x*size/HEIGHT,x1=left+(x+1)*size/HEIGHT;
                                int v=(sums[y1*stride+x1]-sums[y1*stride+x0]-sums[y0*stride+x1]+sums[y0*stride+x0])/((x1-x0)*(y1-y0));
                                block[y*WIDTH+x]=v;
                                total+=v;squares+=v*v;
                            }
                        }
                        double energy=squares-total*(double)total/AREA;
                        if(energy<AREA*16*16)continue;
                        for(Template t:words)if(t.word.equals(best.word)){
                            float dot=0;
                            for(int i=0;i<AREA;i++)dot+=t.weights[i]*block[i];
                            float score=(float)(Math.abs(dot)/Math.sqrt(energy));
                            if(score>best.strength)best=new Result(t.word,score,left+size,top+size/2,size);
                        }
                    }
                }
            }
        }
        return best;
    }

    /** A cross is corroboration only within an already identified advertising close control. */
    static boolean cross(int[] argb,int w,int h){
        if(w<14||h<14||w>256||h>256||argb.length!=w*h)return false;
        int radius=Math.min(w,h)/2;
        for(int limit=radius*4/5;limit>=radius/3;limit-=Math.max(2,radius/6)){
            int bright=0,dark=0;
            for(int i=2;i<=6;i++){
                int j=limit*i/7;
                for(int sign:new int[]{-1,1})for(int other:new int[]{-1,1}){
                    int x=w/2+sign*j,y=h/2+other*j;
                    int stroke=argb[y*w+x]>>8&255;
                    int bg=((argb[(h/2)*w+x]>>8&255)+(argb[y*w+w/2]>>8&255))/2;
                    if(stroke-bg>55)bright++;
                    if(bg-stroke>55)dark++;
                }
            }
            if(Math.max(bright,dark)>=17)return true;
        }
        return false;
    }
}
