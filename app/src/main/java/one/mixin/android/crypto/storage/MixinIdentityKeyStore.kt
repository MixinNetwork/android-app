package one.mixin.android.crypto.storage

import android.content.Context
import one.mixin.android.crypto.SessionUtil
import one.mixin.android.crypto.db.IdentityDao
import one.mixin.android.crypto.db.SignalDatabase
import one.mixin.android.crypto.vo.Identity
import one.mixin.android.session.Session
import org.whispersystems.libsignal.IdentityKey
import org.whispersystems.libsignal.IdentityKeyPair
import org.whispersystems.libsignal.SignalProtocolAddress
import org.whispersystems.libsignal.state.IdentityKeyStore
import timber.log.Timber

class MixinIdentityKeyStore(
    private val context: Context,
    private val sessionStore: MixinSessionStore? = null,
) : IdentityKeyStore {
    private val dao: IdentityDao = SignalDatabase.getDatabase(context).identityDao()

    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? {
        val identity = dao.getIdentity(address.toString())
        return identity?.getIdentityKey()
    }

    override fun getIdentityKeyPair(): IdentityKeyPair {
        return dao.getLocalIdentity().getIdentityKeyPair()
    }

    override fun getLocalRegistrationId(): Int {
        return dao.getLocalIdentity().registrationId!!
    }

    override fun saveIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
    ): Boolean {
        return saveIdentityKey(address, identityKey)
    }

    override fun isTrustedIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
        direction: IdentityKeyStore.Direction,
    ): Boolean {
        synchronized(LOCK) {
            val ourNumber = Session.getAccountId()
            val theirAddress = address.name

            if (ourNumber == null) {
                return false
            }
            if (ourNumber == address.name) {
                return identityKey == dao.getLocalIdentity().getIdentityKey()
            }

            return when (direction) {
                IdentityKeyStore.Direction.SENDING -> isTrustedForSending(identityKey, dao.getIdentity(theirAddress))
                IdentityKeyStore.Direction.RECEIVING -> true
            }
        }
    }

    private fun saveIdentityKey(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
    ): Boolean {
        synchronized(LOCK) {
            val signalAddress = address.name
            val identity = dao.getIdentity(signalAddress)
            if (identity == null) {
                Timber.tag(TAG).w("Saving new identity...%s", address)
                dao.insert(Identity(signalAddress, null, identityKey.serialize(), null, null, System.currentTimeMillis()))
                return true
            }

            if (identity.getIdentityKey() != identityKey) {
                dao.insert(Identity(signalAddress, null, identityKey.serialize(), null, null, System.currentTimeMillis()))
                Timber.tag(TAG).w("Replacing existing identity...%s", address)
                if (sessionStore != null) {
                    sessionStore.archiveSiblingSessions(address)
                } else {
                    SessionUtil.archiveSiblingSessions(context, address)
                }
                return true
            }
            return false
        }
    }

    private fun isTrustedForSending(
        identityKey: IdentityKey,
        identity: Identity?,
    ): Boolean {
        if (identity == null) {
            Timber.tag(TAG).w("Nothing here, returning true...")
            return true
        }

        if (identityKey != identity.getIdentityKey()) {
            Timber.tag(TAG).w("Identity keys don't match...")
            return false
        }
        return true
    }

    fun removeIdentity(address: SignalProtocolAddress) {
        synchronized(LOCK) {
            dao.deleteIdentity(address.name)
        }
    }

    companion object {
        private val TAG = MixinIdentityKeyStore::class.java.simpleName
        private val LOCK = Any()
    }
}
