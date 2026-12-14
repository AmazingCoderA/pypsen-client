package pypsen.client.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ExplosionS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pypsen.client.PypsenClient;

@Mixin(ClientPlayNetworkHandler.class)
public class NetworkMixin {

    @Inject(method = "onEntityVelocityUpdate", at = @At("HEAD"), cancellable = true)
    private void pypsen$onVelocity(EntityVelocityUpdateS2CPacket packet, CallbackInfo ci) {
        if (PypsenClient.velocityOn && MinecraftClient.getInstance().player != null) {
            if (packet.getId() == MinecraftClient.getInstance().player.getId()) {
                ci.cancel();
            }
        }
    }

    @Inject(method = "onExplosion", at = @At("HEAD"), cancellable = true)
    private void pypsen$onExplosion(ExplosionS2CPacket packet, CallbackInfo ci) {
        if (PypsenClient.velocityOn) {
            // Explosion knockback is applied together with the visual/sound
            // packet, so dropping it also keeps the client from being pushed.
            ci.cancel();
        }
    }
}
