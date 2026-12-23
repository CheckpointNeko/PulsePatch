package pulse.mixin;

import net.minecraft.server.packs.repository.*;
import net.minecraft.world.level.storage.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import pulse.PulseServer;

@Mixin(ServerPacksSource.class)
abstract class BootMixin {
    @Inject(method="createPackRepository(Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;)Lnet/minecraft/server/packs/repository/PackRepository;",at=@At("RETURN"))
    private static void pulsepatch$prepare(LevelStorageSource.LevelStorageAccess access, CallbackInfoReturnable<PackRepository> cir) {
        PulseServer.prepare(access.getLevelPath(LevelResource.ROOT),cir.getReturnValue());
    }
}
