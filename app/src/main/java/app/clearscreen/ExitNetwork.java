package app.clearscreen;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** A fixed, data-only convolutional detector and CTC text reader for exit controls.
 * The optional weight file is pinned before decoding. Nothing in it describes
 * callbacks, operators or actions. All inputs are local, single-button crops. */
final class ExitNetwork {
    static final String PATH="0-update/exit-vision-v2.json";
    static final String PIN="e7ab41faeef0eb418bec0f06d98b1d2f8e61c20c075692faa14ab9efbcb617e6";
    static final int LIMIT=1024*1024;
    private static final int W=72,H=32;
    private static final String ALPHABET="_跳过過关閉關闭广告廣skipcloe×";
    private static final String[] CLASSES={"","跳过","跳過","关闭","關閉","跳过广告","跳過廣告","关闭广告","關閉廣告","skip","close","×"};
    private final Conv[] backbone;
    private final Weights ocr,hidden,head;

    private static class Weights {
        final float[] w,bias;
        Weights(ByteBuffer b,int in,int out){
            w=new float[in*out];bias=new float[out];
            for(int i=0;i<w.length;i++)w[i]=b.getFloat();
            for(int i=0;i<bias.length;i++)bias[i]=b.getFloat();
        }
        float[] apply(float[] input,boolean positive){
            float[] result=new float[bias.length];
            int i=0;
            for(int j=0;j<result.length;j++){
                float value=bias[j];
                for(float v:input)value+=v*w[i++];
                result[j]=positive?Math.max(value,0):value;
            }
            return result;
        }
    }

    private static final class Conv extends Weights {
        final int width,height,sx,sy,depth;
        Conv(ByteBuffer buffer,int width,int height,int depth,int out,int sx,int sy){
            super(buffer,depth*9,out);
            this.width=width;this.height=height;this.depth=depth;this.sx=sx;this.sy=sy;
        }
        // NCHW, same one-pixel zero border as training. Weights already include batch norm.
        float[] forward(float[] input){
            int cols=width/sx,rows=height/sy;
            int area=cols*rows;
            float[] output=new float[area*bias.length];
            for(int oc=0;oc<bias.length;oc++){
                int plane=oc*area;
                Arrays.fill(output,plane,plane+area,bias[oc]);
                int weight=oc*depth*9;
                for(int ic=0;ic<depth;ic++){
                    for(int ky=-1;ky<=1;ky++){
                        float left=w[weight++],mid=w[weight++],right=w[weight++];
                        for(int y=0;y<rows;y++){
                            int py=y*sy+ky;
                            if(py<0||py>=height)continue;
                            int p=(ic*height+py)*width;
                            int o=plane+y*cols;
                            output[o]+=input[p]*mid+input[p+1]*right;
                            int end=sx==1?cols-1:cols;
                            for(int x=1;x<end;x++){
                                p+=sx;
                                output[o+x]+=input[p-1]*left+input[p]*mid+input[p+1]*right;
                            }
                            if(end<cols)output[o+end]+=input[p]*left+input[p+1]*mid;
                        }
                    }
                }
                for(int i=plane;i<plane+area;i++)output[i]=Math.max(0,output[i]);
            }
            return output;
        }
    }

    ExitNetwork(byte[] parameters)throws IOException{
        if(parameters.length!=4+69136*4||parameters[0]!='J'||parameters[1]!='P'||parameters[2]!='V'||parameters[3]!='2')
            throw new IOException("识别网络结构不匹配");
        ByteBuffer stream=ByteBuffer.wrap(parameters).order(ByteOrder.LITTLE_ENDIAN);
        stream.position(4);
        backbone=new Conv[]{new Conv(stream,72,32,1,12,2,2),new Conv(stream,36,16,12,20,2,2),
                new Conv(stream,18,8,20,32,1,2),new Conv(stream,18,4,32,40,1,1),new Conv(stream,18,4,40,40,1,1)};
        ocr=new Weights(stream,40*4,ALPHABET.length());
        hidden=new Weights(stream,40*2*6,64);
        head=new Weights(stream,64,CLASSES.length+4);
        if(stream.hasRemaining())throw new IOException("识别包包含未知数据");
    }

    static final class Detection {
        final String text;
        final float score,x,y,width,height;
        final boolean agrees;
        Detection(int index,float confidence,boolean agrees,float[] output){
            text=CLASSES[index];score=confidence;this.agrees=agrees;
            int b=CLASSES.length;
            x=output[b];y=output[b+1];width=output[b+2];height=output[b+3];
        }
        boolean accepted(boolean namedIcon){
            // Short visually confusable captions need a stronger margin.
            float threshold=text.equals("跳过")?.995f:
                    text.equals("跳過")||text.equals("关闭")||text.equals("關閉")?.99995f:.9995f;
            if(text.isEmpty()||!agrees||score<threshold||Math.abs(x-.5f)>.18f||Math.abs(y-.5f)>.20f
                    ||width<.1f||width>1.04f||height<.20f||height>.96f)return false;
            return !text.equals("×")||namedIcon&&score>.998f;
        }
    }

    private static int gray(int pixel){
        return (77*(pixel>>16&255)+150*(pixel>>8&255)+29*(pixel&255)+128)>>8;
    }
    Detection detect(int[] pixels,int width,int height){
        if(width<=0||height<=0||width>512||height>512||pixels.length!=width*height)return null;
        return detect(pixels,width,0,0,width,height);
    }
    Detection detect(int[] pixels,int stride,int x0,int y0,int width,int height){
        if(stride<=0||stride>512||x0<0||y0<0||x0>=stride||y0>=pixels.length/stride
                ||width<12||height<9||width>stride-x0||height>pixels.length/stride-y0)return null;
        float[] input=new float[H*W];
        double sum=0,square=0;
        for(int y=0;y<H;y++){
            float v=Math.max(0,(y+.5f)*height/H-.5f);
            int iy=(int)v;
            int a=(y0+iy)*stride+x0,b=iy+1<height?a+stride:a;
            float fy=v-iy;
            for(int x=0;x<W;x++){
                float u=Math.max(0,(x+.5f)*width/W-.5f);
                int left=(int)u,right=Math.min(width-1,left+1);
                float fx=u-left;
                float top=gray(pixels[a+left])*(1-fx)+gray(pixels[a+right])*fx;
                float bot=gray(pixels[b+left])*(1-fx)+gray(pixels[b+right])*fx;
                float g=top*(1-fy)+bot*fy;
                input[y*W+x]=g;sum+=g;square+=g*g;
            }
        }
        double mean=sum/input.length,sd=Math.sqrt(Math.max(0,square/input.length-mean*mean));
        if(sd<7)return null;
        float scale=(float)(1/Math.max(12,sd));
        for(int i=0;i<input.length;i++)input[i]=(input[i]-(float)mean)*scale;
        for(Conv layer:backbone)input=layer.forward(input);
        float[] features=new float[40*2*6];
        for(int c=0;c<40;c++)for(int y=0;y<2;y++)for(int x=0;x<6;x++){
            int p=(c*4+y*2)*18+x*3;
            features[(c*2+y)*6+x]=(input[p]+input[p+1]+input[p+2]+input[p+18]+input[p+19]+input[p+20])/6;
        }
        float[] pred=head.apply(hidden.apply(features,true),false);
        int best=0;
        for(int i=1;i<CLASSES.length;i++)if(pred[i]>pred[best])best=i;
        double total=0;
        for(int i=0;i<CLASSES.length;i++)total+=Math.exp(pred[i]-pred[best]);
        boolean same=best>0&&total<1.15&&agrees(input,CLASSES[best]);
        return new Detection(best,(float)(1/total),same,pred);
    }

    /** Collapse repeats and CTC blanks. Both heads must independently read the entire exit label. */
    private boolean agrees(float[] data,String expected){
        int last=-1,length=0;
        for(int col=0;col<18;col++){
            int best=0;
            float peak=-Float.MAX_VALUE;
            for(int symbol=0;symbol<ALPHABET.length();symbol++){
                float logit=ocr.bias[symbol];
                int w=symbol*160;
                for(int j=0;j<160;j++)logit+=data[col+18*j]*ocr.w[w+j];
                if(logit>peak){best=symbol;peak=logit;}
            }
            if(best!=last&&best!=0){
                if(length>=expected.length()||expected.charAt(length++)!=ALPHABET.charAt(best))return false;
            }
            last=best;
        }
        return length==expected.length();
    }
}
