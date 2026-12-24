package pp.hooks;
import io.netty.channel.ChannelHandlerContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pp.*;
@Mixin(targets=Names.CONNECTION,remap=false)
abstract class JoinHook {
    @Inject(method="channelActive(Lio/netty/channel/ChannelHandlerContext;)V",at=@At("HEAD"),remap=false)
    private void pulsepatch$active(ChannelHandlerContext ctx,CallbackInfo ci){Join.attach(ctx,this);}
}
