package clientchronicle.mixin;

import clientchronicle.Net;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sees every packet of the client's connection on the network thread, before the game handles it,
 * so timestamps are as close to the wire as a mod can get.
 */
@Mixin(Connection.class)
public abstract class MixinConnection {

    @Shadow
    public abstract PacketFlow getReceiving();

    @Inject(method = "channelRead0", at = @At("HEAD"))
    private void clientchronicle$inbound(ChannelHandlerContext ctx, Packet<?> packet, CallbackInfo ci) {
        if (getReceiving() == PacketFlow.CLIENTBOUND) {
            Net.inbound(packet);
        }
    }

    @Inject(method = "sendPacket", at = @At("HEAD"))
    private void clientchronicle$outbound(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (getReceiving() == PacketFlow.CLIENTBOUND) {
            Net.outbound(packet);
        }
    }
}
