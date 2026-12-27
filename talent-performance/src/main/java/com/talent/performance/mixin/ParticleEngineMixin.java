package com.talent.performance.mixin;

import com.talent.performance.TalentPerformance;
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
    private void talent$noParticles(ParticleOptions options, double x, double y, double z,
                                    double xSpeed, double ySpeed, double zSpeed,
                                    CallbackInfoReturnable<Particle> info) {
        if (TalentPerformance.noParticles) info.setReturnValue(null);
    }
}
