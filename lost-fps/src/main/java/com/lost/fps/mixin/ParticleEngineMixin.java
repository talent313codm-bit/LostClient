package com.lost.fps.mixin;

import com.lost.fps.LostFps;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** While particles are off, new particles are never created. */
@Mixin(ParticleEngine.class)
public class ParticleEngineMixin {
    @Inject(method = "createParticle", at = @At("HEAD"), cancellable = true)
    private void lost$noParticles(ParticleOptions options, double x, double y, double z,
                                    double xSpeed, double ySpeed, double zSpeed,
                                    CallbackInfoReturnable<Particle> info) {
        if (LostFps.noParticles) info.setReturnValue(null);
    }
}
