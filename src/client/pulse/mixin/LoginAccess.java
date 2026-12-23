package pulse.mixin;

import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClientHandshakePacketListenerImpl.class)
public interface LoginAccess {
    @Accessor("updateStatus") Consumer<Component> pulsepatch$status();
    @Accessor("connection") Connection pulsepatch$connection();
}
