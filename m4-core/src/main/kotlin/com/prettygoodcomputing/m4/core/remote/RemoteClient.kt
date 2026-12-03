package com.prettygoodcomputing.m4.core.remote

import com.prettygoodcomputing.m4.protocol.RemoteCommand
import com.prettygoodcomputing.m4.protocol.RemoteStatus

/**
 * Talks to the player over the remote protocol. Each call answers once on the main thread, unless it is canceled
 * first; it returns null, without answering, when there is no address to send to.
 */
interface RemoteClient {

    /**
     * code is the HTTP status, 0 when the request failed. sent is false only when the request surely never reached
     * the player, so it can be sent again without the player seeing it twice.
     */
    class Result(val code: Int, val status: RemoteStatus?, val sent: Boolean = true)

    /** With waitVersion, the player holds the answer until its status version is no longer waitVersion. */
    fun getStatus(waitVersion: Long?, onResult: (Result) -> Unit): Cancelable?

    fun send(command: RemoteCommand, onResult: (Result) -> Unit): Cancelable?
}
