package pulse;

import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;

final class ClientVersions {
    private ClientVersions(){}
    // Non-semantic Fabric versions may use lexical comparison. Do not infer "newer" from it.
    static boolean newer(Version local,String offered) {
        if(!(local instanceof SemanticVersion))return false;
        try{
            Version target=Version.parse(offered);
            return target instanceof SemanticVersion && local.compareTo(target)>0;
        }catch(VersionParsingException unsupported){return false;}
    }
}
