/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.messaging.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaPlayer.OnCompletionListener
import android.net.Uri
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.util.LinkedList

/**
 * This class is provides the same interface and functionality as android.media.AsyncPlayer
 * with the following differences:
 * - whenever audio is played, audio focus is requested,
 * - whenever audio playback is stopped or the playback completed, audio focus is abandoned.
 *
 * This file has been copied from com.android.server.NotificationPlayer. The only modification is
 * the addition of a volume parameter. Hopefully the framework will adapt AsyncPlayer to support
 * all the functionality in this class, at which point this one can be deleted.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(CreationAndCompletionThread 的 Looper 载体/
 * synchronized(this)+notify 的握手、mCompletionHandlingLock 上的线程换血、
 * focus 请求/放弃分支与延迟告警阈值逐行保留)。
 *
 * S13③:Class-0 音腿(旧 BugleNotifications.playObservableConversationNotificationSound)
 * 落 ClassZeroActivity,本类随腿同迁 src/ → :app(Factory 上下文两行改构造注入 context;
 * play 的 5 秒停/半音量/铃声模式门在调用侧 ClassZeroActivity,见其 KDoc)。
 */
class NotificationPlayer(private val mContext: Context, tag: String?) : OnCompletionListener {
    private class Command {
        var code = 0
        var uri: Uri? = null
        var looping = false
        var stream = 0
        var volume = 0f
        var requestTime: Long = 0
        var releaseFocus = false

        override fun toString(): String {
            return ("{ code=" + code + " looping=" + looping + " stream=" + stream
                + " uri=" + uri + " }")
        }
    }

    private val mCmdQueue = LinkedList<Command>()

    private var mLooper: Looper? = null

    /*
     * Besides the use of audio focus, the only implementation difference between AsyncPlayer and
     * NotificationPlayer resides in the creation of the MediaPlayer. For the completion callback,
     * OnCompletionListener, to be called at the end of the playback, the MediaPlayer needs to
     * be created with a looper running so its event handler is not null.
     */
    private inner class CreationAndCompletionThread(val mCmd: Command) :
        Thread() {
        override fun run() {
            Looper.prepare()
            mLooper = Looper.myLooper()
            synchronized(this) {
                val audioManager = mContext
                    .getSystemService(Context.AUDIO_SERVICE) as AudioManager
                try {
                    val player = MediaPlayer()
                    val attributes = AudioAttributes.Builder()
                    attributes.setLegacyStreamType(mCmd.stream)
                    player.setAudioAttributes(attributes.build())
                    player.setDataSource(mContext, mCmd.uri!!)
                    player.isLooping = mCmd.looping
                    player.setVolume(mCmd.volume, mCmd.volume)
                    player.prepare()
                    if ((mCmd.uri != null) && (mCmd.uri!!.encodedPath != null) &&
                        (mCmd.uri!!.encodedPath!!.isNotEmpty())
                    ) {
                        audioManager.requestAudioFocus(
                            null, mCmd.stream,
                            if (mCmd.looping) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                            else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                        )
                    }
                    player.setOnCompletionListener(this@NotificationPlayer)
                    player.start()
                    if (mPlayer != null) {
                        mPlayer!!.release()
                    }
                    mPlayer = player
                } catch (e: Exception) {
                    LogUtil.w(mTag, "error loading sound for " + mCmd.uri, e)
                }
                mAudioManager = audioManager
                (this as java.lang.Object).notify()
            }
            Looper.loop()
        }
    }

    private fun startSound(cmd: Command) {
        // Preparing can be slow, so if there is something else
        // is playing, let it continue until we're done, so there
        // is less of a glitch.
        try {
            if (mDebug) {
                LogUtil.d(mTag, "Starting playback")
            }
            //-----------------------------------
            // This is were we deviate from the AsyncPlayer implementation and create the
            // MediaPlayer in a new thread with which we're synchronized
            synchronized(mCompletionHandlingLock) {
                // if another sound was already playing, it doesn't matter we won't get notified
                // of the completion, since only the completion notification of the last sound
                // matters
                if ((mLooper != null) &&
                    (mLooper!!.thread.state != Thread.State.TERMINATED)
                ) {
                    mLooper!!.quit()
                }
                mCompletionThread = CreationAndCompletionThread(cmd)
                synchronized(mCompletionThread!!) {
                    mCompletionThread!!.start()
                    (mCompletionThread as java.lang.Object).wait()
                }
            }
            //-----------------------------------

            val delay = SystemClock.elapsedRealtime() - cmd.requestTime
            if (delay > 1000) {
                LogUtil.w(mTag, "Notification sound delayed by ${delay}msecs")
            }
        } catch (e: Exception) {
            LogUtil.w(mTag, "error loading sound for " + cmd.uri, e)
        }
    }

    private fun stopSound(cmd: Command) {
        if (mPlayer == null) {
            return
        }
        val delay = SystemClock.elapsedRealtime() - cmd.requestTime
        if (delay > 1000) {
            LogUtil.w(mTag, "Notification stop delayed by ${delay}msecs")
        }
        mPlayer!!.stop()
        mPlayer!!.release()
        mPlayer = null
        if (cmd.releaseFocus && mAudioManager != null) {
            mAudioManager!!.abandonAudioFocus(null)
        }
        mAudioManager = null
        if ((mLooper != null) && (mLooper!!.thread.state != Thread.State.TERMINATED)) {
            mLooper!!.quit()
        }
    }

    private inner class CmdThread :
        Thread("NotificationPlayer-$mTag") {
        override fun run() {
            while (true) {
                val cmd: Command

                synchronized(mCmdQueue) {
                    if (mDebug) {
                        LogUtil.d(mTag, "RemoveFirst")
                    }
                    cmd = mCmdQueue.removeFirst()
                }

                when (cmd.code) {
                    PLAY -> {
                        if (mDebug) {
                            LogUtil.d(mTag, "PLAY")
                        }
                        startSound(cmd)
                    }
                    STOP -> {
                        if (mDebug) {
                            LogUtil.d(mTag, "STOP")
                        }
                        stopSound(cmd)
                    }
                }

                synchronized(mCmdQueue) {
                    if (mCmdQueue.size == 0) {
                        // nothing left to do, quit
                        // doing this check after we're done prevents the case where they
                        // added it during the operation from spawning two threads and
                        // trying to do them in parallel.
                        mThread = null
                        releaseWakeLock()
                        return
                    }
                }
            }
        }
    }

    override fun onCompletion(mp: MediaPlayer) {
        if (mAudioManager != null) {
            mAudioManager!!.abandonAudioFocus(null)
        }
        // if there are no more sounds to play, end the Looper to listen for media completion
        synchronized(mCmdQueue) {
            if (mCmdQueue.size == 0) {
                synchronized(mCompletionHandlingLock) {
                    if (mLooper != null) {
                        mLooper!!.quit()
                    }
                    mCompletionThread = null
                }
            }
        }
    }

    private val mTag: String = tag ?: "NotificationPlayer"
    private var mThread: CmdThread? = null
    private var mCompletionThread: CreationAndCompletionThread? = null
    private val mCompletionHandlingLock = Any()
    private var mPlayer: MediaPlayer? = null
    private var mWakeLock: PowerManager.WakeLock? = null
    private var mAudioManager: AudioManager? = null

    // The current state according to the caller.  Reality lags behind
    // because of the asynchronous nature of this class.
    private var mState = STOP

    /**
     * Start playing the sound.  It will actually start playing at some
     * point in the future.  There are no guarantees about latency here.
     * Calling this before another audio file is done playing will stop
     * that one and start the new one.
     *
     * @param uri The URI to play.  (see [MediaPlayer.setDataSource])
     * @param looping Whether the audio should loop forever.
     * (see [MediaPlayer.setLooping])
     * @param stream the AudioStream to use.
     * (see [MediaPlayer.setAudioStreamType])
     * @param volume The volume at which to play this sound, as a fraction of the system volume for
     * the relevant stream type. A value of 1 is the maximum and means play at the system
     * volume with no attenuation.
     */
    fun play(uri: Uri?, looping: Boolean, stream: Int, volume: Float) {
        val cmd = Command()
        cmd.requestTime = SystemClock.elapsedRealtime()
        cmd.code = PLAY
        cmd.uri = uri
        cmd.looping = looping
        cmd.stream = stream
        cmd.volume = volume
        synchronized(mCmdQueue) {
            enqueueLocked(cmd)
            mState = PLAY
        }
    }

    /** Same as calling stop(true) */
    fun stop() {
        stop(true)
    }

    /**
     * Stop a previously played sound.  It can't be played again or unpaused
     * at this point.  Calling this multiple times has no ill effects.
     * @param releaseAudioFocus whether to release audio focus
     */
    fun stop(releaseAudioFocus: Boolean) {
        synchronized(mCmdQueue) {
            // This check allows stop to be called multiple times without starting
            // a thread that ends up doing nothing.
            if (mState != STOP) {
                val cmd = Command()
                cmd.requestTime = SystemClock.elapsedRealtime()
                cmd.code = STOP
                cmd.releaseFocus = releaseAudioFocus
                enqueueLocked(cmd)
                mState = STOP
            }
        }
    }

    private fun enqueueLocked(cmd: Command) {
        mCmdQueue.add(cmd)
        if (mThread == null) {
            acquireWakeLock()
            mThread = CmdThread()
            mThread!!.start()
        }
    }

    private fun acquireWakeLock() {
        if (mWakeLock != null) {
            mWakeLock!!.acquire()
        }
    }

    private fun releaseWakeLock() {
        if (mWakeLock != null) {
            mWakeLock!!.release()
        }
    }

    companion object {
        private const val PLAY = 1
        private const val STOP = 2
        private const val mDebug = false
    }
}
