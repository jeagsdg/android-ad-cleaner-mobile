package app.clearscreen;

import java.io.IOException;

final class VisualData {
    static byte[] fetch()throws IOException{
        try{return GithubReleaseFiles.readDirect(ExitNetwork.PATH,true,ExitNetwork.LIMIT);}
        catch(IOException unavailable){
            try{return GithubReleaseFiles.readDirect(ExitNetwork.PATH,false,ExitNetwork.LIMIT);}
            catch(IOException blocked){return GithubReleaseFiles.readArchiveEntry(ExitNetwork.PATH,ExitNetwork.LIMIT);}
        }
    }
    private VisualData(){}
}
