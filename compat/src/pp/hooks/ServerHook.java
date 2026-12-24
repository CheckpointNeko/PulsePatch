package pp.hooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pp.*;
@Mixin(targets=Names.DEDICATED,remap=false)
abstract class ServerHook {
    @Inject(method="<init>",at=@At("RETURN"),remap=false)
    private void pulsepatch$start(CallbackInfo ci){Host.start();}
    @ModifyVariable(method=Names.CONSOLE,at=@At("HEAD"),argsOnly=true,ordinal=0,remap=false)
    private String pulsepatch$console(String input){return Packs.console(input);}
}
