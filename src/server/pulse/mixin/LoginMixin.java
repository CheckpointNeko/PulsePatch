package pulse.mixin;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pulse.LoginHost;

@Mixin(ServerLoginPacketListenerImpl.class)
abstract class LoginMixin implements LoginHost.Access {
    @Shadow private int tick;
    @Shadow @Final private Connection connection;
    @Shadow private GameProfile authenticatedProfile;
    public Connection pulsepatch$connection(){return connection;}
    public GameProfile pulsepatch$profile(){return authenticatedProfile;}

    @Inject(method="tick",at=@At("HEAD"))
    private void pulsepatch$downloadTime(CallbackInfo ci) {
        if (tick>=400 && LoginHost.transferring(this)) tick=200;
    }
}
