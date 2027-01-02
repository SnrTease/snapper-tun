package dev.snrtease.snapper.core

import android.net.DnsResolver
import android.net.Network
import android.os.CancellationSignal
import android.system.ErrnoException
import android.system.OsConstants
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.LocalDNSTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Android 10+ ([minSdk = 29]) raw DNS transport wired directly to the underlying non-VPN [Network]
 * via [DnsResolver.rawQuery] so local DNS never loops back into `tun0`.
 */
class AndroidLocalDNSTransport(
    private val underlyingNetworkProvider: () -> Network?,
) : LocalDNSTransport {

    override fun raw(): Boolean = true

    override fun exchange(ctx: ExchangeContext, message: ByteArray) {
        val network = underlyingNetworkProvider()
        if (network == null) {
            ctx.errnoCode(OsConstants.ENETUNREACH)
            return
        }

        val cancellationSignal = CancellationSignal()
        val latch = CountDownLatch(1)
        val failureRef = AtomicReference<Throwable?>(null)

        ctx.onCancel {
            cancellationSignal.cancel()
            latch.countDown()
        }

        try {
            DnsResolver.getInstance().rawQuery(
                network,
                message,
                DnsResolver.FLAG_EMPTY,
                Dispatchers.IO.asExecutor(),
                cancellationSignal,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(answer: ByteArray, rcode: Int) {
                        try {
                            if (rcode == 0) {
                                ctx.rawSuccess(answer)
                            } else {
                                ctx.errorCode(rcode)
                            }
                        } finally {
                            latch.countDown()
                        }
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        try {
                            val errno = (error.cause as? ErrnoException)?.errno
                            if (errno != null) {
                                ctx.errnoCode(errno)
                            } else {
                                failureRef.set(error)
                            }
                        } finally {
                            latch.countDown()
                        }
                    }
                },
            )
            val completed = latch.await(DNS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!completed) {
                cancellationSignal.cancel()
                ctx.errnoCode(OsConstants.ETIMEDOUT)
            }
        } catch (error: Exception) {
            failureRef.compareAndSet(null, error)
        }

        failureRef.get()?.let { throw it }
    }

    override fun lookup(ctx: ExchangeContext, network: String, domain: String) {
        val activeNetwork = underlyingNetworkProvider()
        if (activeNetwork == null) {
            ctx.errnoCode(OsConstants.ENETUNREACH)
            return
        }
        val addresses = activeNetwork.getAllByName(domain)
            .filter { addr ->
                when (network) {
                    "ip4" -> addr.address.size == 4
                    "ip6" -> addr.address.size == 16
                    else -> true
                }
            }
            .mapNotNull(InetAddress::getHostAddress)
            .joinToString("\n")
        ctx.success(addresses)
    }

    private companion object {
        const val DNS_TIMEOUT_SECONDS = 5L
    }
}
