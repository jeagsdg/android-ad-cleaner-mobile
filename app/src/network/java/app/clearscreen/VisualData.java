package app.clearscreen;

import java.io.IOException;

final class VisualData {
    static byte[] fetch()throws IOException{
        try{return GithubReleaseFiles.readDirect(ExitReader.PATH,true,ExitReader.LIMIT);}
        catch(IOException unavailable){
            try{return GithubReleaseFiles.readDirect(ExitReader.PATH,false,ExitReader.LIMIT);}
            catch(IOException blocked){return GithubReleaseFiles.readArchiveEntry(ExitReader.PATH,ExitReader.LIMIT);}
        }
    }
    private VisualData(){}
}
