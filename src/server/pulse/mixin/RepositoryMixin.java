package pulse.mixin;

import java.util.*;
import net.minecraft.server.packs.repository.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import pulse.MemoryPack;

@Mixin(PackRepository.class)
abstract class RepositoryMixin {
    @Inject(method="discoverAvailable", at=@At("RETURN"), cancellable=true)
    private void pulsepatch$discover(CallbackInfoReturnable<Map<String,Pack>> result) {
        Pack pack = MemoryPack.forRepository(this);
        if (pack == null) return;
        Map<String,Pack> packs = new LinkedHashMap<>(result.getReturnValue());
        if (packs.putIfAbsent(MemoryPack.ID, pack) != null) throw new IllegalStateException("PulsePatch pack ID collision");
        result.setReturnValue(Collections.unmodifiableMap(packs));
    }
}
