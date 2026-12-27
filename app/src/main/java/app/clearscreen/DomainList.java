package app.clearscreen;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Exact host files and whole-domain ABP rules. Unsupported syntax is never
 * broadened into a host block, and an exception affects its own source only. */
final class DomainList {
    private final String[] exact,tree,exceptions;
    final int ignored,duplicates;
    private DomainList(Set<String> singles,Set<String> suffixes,Set<String> pass,int ignored,int duplicates){
        exact=sorted(singles);tree=sorted(suffixes);exceptions=sorted(pass);
        this.ignored=ignored;this.duplicates=duplicates;
    }
    private static String[] sorted(Set<String> set){
        String[] entries=set.toArray(new String[0]);Arrays.sort(entries);return entries;
    }
    static DomainList parse(String raw)throws IOException{
        if(raw==null||raw.length()>DnsSources.MAX_BYTES||raw.indexOf(0)>=0)throw new IOException("域名列表内容无效");
        int ignored=0,duplicates=0;
        Set<String> exact=new HashSet<>(),tree=new HashSet<>(),pass=new HashSet<>();
        try(BufferedReader lines=new BufferedReader(new StringReader(raw))){
            for(String row;(row=lines.readLine())!=null;){
                if(Thread.currentThread().isInterrupted())throw new IOException("已取消读取");
                if(row.startsWith("\ufeff"))row=row.substring(1);
                String line=row.trim();
                if(line.isEmpty()||line.startsWith("!")||line.startsWith("#")||line.startsWith("["))continue;
                if(line.length()>1024){ignored++;continue;}
                int comment=line.indexOf('#');
                if(comment>0&&Character.isWhitespace(line.charAt(comment-1)))line=line.substring(0,comment).trim();
                Set<String> dest=exact;
                if(line.startsWith("||")||line.startsWith("@@||")){
                    if(!line.endsWith("^")){ignored++;continue;}
                    boolean allow=line.startsWith("@@");
                    line=line.substring(allow?4:2,line.length()-1);
                    dest=allow?pass:tree;
                }else if(line.startsWith("0.0.0.0")||line.startsWith("127.0.0.1")||line.startsWith("::")){
                    String[] tokens=line.split("\\s+");
                    if(tokens.length!=2||!(tokens[0].equals("0.0.0.0")||tokens[0].equals("127.0.0.1")||tokens[0].equals("::"))){
                        ignored++;continue;
                    }
                    line=tokens[1];
                }
                String name=DomainRules.normalize(line);
                if(name==null||!DomainRules.canBlockHost(name)||name.endsWith(".local")||isPublicZone(name)
                        ||dest==tree&&DomainRules.coversProtected(name)){
                    ignored++;continue;
                }
                if(!dest.add(name))duplicates++;
            }
        }
        if(exact.isEmpty()&&tree.isEmpty())throw new IOException("没有可用的广告域名，请检查列表格式");
        return new DomainList(exact,tree,pass,ignored,duplicates);
    }
    int size(){return exact.length+tree.length;}
    private static boolean isPublicZone(String name){
        int dot=name.indexOf('.');
        if(dot<=0||name.length()!=dot+3)return false;
        switch(name.substring(0,dot)){
            case "com":case "net":case "gov":case "org":case "co":case "ac":case "edu":return true;
            default:return false;
        }
    }
    int exemptions(){return exceptions.length;}
    int subdomains(){return tree.length;}
    private static boolean includes(String[] entries,String host){
        if(entries.length==0)return false;
        String current=host;
        while(true){
            if(Arrays.binarySearch(entries,current)>=0)return true;
            int dot=current.indexOf('.');
            if(dot<0)return false;
            current=current.substring(dot+1);
        }
    }
    boolean blocks(String host){
        return DomainRules.canBlockHost(host)&&!includes(exceptions,host)
                &&(Arrays.binarySearch(exact,host)>=0||includes(tree,host));
    }
    static final class Collection {
        static final Collection EMPTY=new Collection(Collections.emptyList(),Collections.emptyList());
        private final List<String> names;
        private final List<DomainList> lists;
        private Collection(List<String> names,List<DomainList> lists){this.names=names;this.lists=lists;}
        static Collection load(Map<String,String> sources)throws IOException{
            return load(sources,null);
        }
        static Collection load(Map<String,String> sources,List<String> unavailable)throws IOException{
            List<String> names=new ArrayList<>();
            List<DomainList> lists=new ArrayList<>();
            for(Map.Entry<String,String> entry:sources.entrySet()){
                try{
                    lists.add(parse(entry.getValue()));
                    names.add(entry.getKey());
                }catch(IOException invalid){
                    if(unavailable==null||Thread.currentThread().isInterrupted())throw invalid;
                    unavailable.add(entry.getKey());
                }
            }
            return new Collection(names,lists);
        }
        String source(String host){
            for(int i=0;i<lists.size();i++)if(lists.get(i).blocks(host))return names.get(i);
            return "";
        }
    }
}
