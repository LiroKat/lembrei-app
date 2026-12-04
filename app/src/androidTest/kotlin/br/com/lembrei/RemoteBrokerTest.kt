package br.com.lembrei

import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.domain.SignedPacket
import br.com.lembrei.family.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import android.content.ContextWrapper
import androidx.room.Room
import br.com.lembrei.data.*
import br.com.lembrei.backup.*
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.edit

class RemoteBrokerTest {
    private val fixture by lazy {
        val runId = InstrumentationRegistry.getArguments().getString("brokerFixtureId")
        require(runId != null && runId.matches(Regex("[a-f0-9]{32}"))) { "Run the debug broker tests with Verify.ps1" }
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        JSONObject(File(cache, "broker-$runId.json").readText())
    }
    private fun keys(name:String):KeyPair {
        val value=fixture.getJSONObject(name);val factory=KeyFactory.getInstance("RSA")
        return KeyPair(factory.generatePublic(X509EncodedKeySpec(DeviceIdentity.unb64(value.getString("public")))),
            factory.generatePrivate(PKCS8EncodedKeySpec(DeviceIdentity.unb64(value.getString("private")))))
    }
    private fun code(name:String)=fixture.getJSONObject(name).getString("public")

    @Before fun clearSyntheticFixtureMailboxes() {
        for(name in listOf("source","admin")) {
            val client=RemoteBrokerClient("http://127.0.0.1:18787",keys(name))
            client.poll(listOf(code("source"),code("admin"))).forEach(client::acknowledge)
        }
    }
    @Test fun encryptedChunksCrossNodeBrokerAndVerifyBeforeBackupReceipt():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"remote-backup-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin");val password="synthetic-fixture-password"
        for((context,name) in listOf(source to "source",admin to "admin"))DeviceIdentity(context).recover(
            br.com.lembrei.domain.RecoveryCrypto.seal(identityBytes(name),password.toCharArray()),password.toCharArray())
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        var pump:Job?=null
        try {
            FamilyStore(source).grant("Fixture",code("admin"))
            val audio=File(File(source.filesDir,"audio").apply {mkdirs()},"fixture.pcm")
            audio.writeBytes(kotlin.random.Random(9).nextBytes(70_000))
            db.records().saveMemory(MemoryRecord(title="Fixture",path=audio.name))
            val handler=AuthenticatedPacketHandler(source,db,allowBackup=false)
            val session=RemoteSession(RemoteBrokerClient("http://127.0.0.1:18787",keys("source")))
            pump=launch(Dispatchers.IO) {while(isActive){session.serveOnce(listOf(code("admin")),handler::handle);delay(100)}}
            val packet=BackupTransfers.remote(admin,db,"http://127.0.0.1:18787",code("source"))
            val files=BackupStore(admin,db).verify(packet.readBytes(),code("source"))
            assertArrayEquals(audio.readBytes(),files["audio/fixture.pcm"])
            assertNotNull(db.backupDeliveries().forRecipient(DeviceIdentity(admin).id()).single().receivedAt)
            // A remote-only recipient has no local host/port to use when repeating its receipt.
            BackupTransfers.confirmReceipt(admin,db,code("source"),packet,"http://127.0.0.1:18787","","")
        } finally {pump?.cancelAndJoin();db.close();root.deleteRecursively()}
    }

    @Test fun rejectedSignedRequestCannotBlockAnotherValidRequest() {
        val sender=RemoteSession(RemoteBrokerClient("http://127.0.0.1:18787",keys("admin")))
        val receiver=RemoteSession(RemoteBrokerClient("http://127.0.0.1:18787",keys("source")))
        val recipient=keys("source");val author=keys("admin")
        fun packet(value:String)=SignedPacket.seal(value.toByteArray(),author.private,recipient.public,DeviceIdentity.fingerprint(recipient.public))
        sender.sendRequest(code("source"),packet("rejected"),UUID.randomUUID().toString())
        val id=UUID.randomUUID().toString()
        sender.sendRequest(code("source"),packet("valid"),id)
        assertEquals(1,receiver.serveOnce(listOf(code("admin"))) {_,bytes ->
            val command=SignedPacket.open(bytes,author.public,recipient.private,DeviceIdentity.fingerprint(recipient.public)).toString(Charsets.UTF_8)
            require(command=="valid")
            SignedPacket.seal("confirmed".toByteArray(),recipient.private,author.public,DeviceIdentity.fingerprint(author.public))
        })
        val response=checkNotNull(sender.peekResponse(code("source"),id))
        assertEquals("confirmed",SignedPacket.open(response.packet,recipient.public,author.private,DeviceIdentity.fingerprint(author.public)).toString(Charsets.UTF_8))
        sender.acknowledgeResponse(response)
    }

    @Test fun untrustedEnvelopeCannotBlockAnAuthenticatedPairedPeer():Unit {
        val source=RemoteBrokerClient("http://127.0.0.1:18787",keys("source"))
        val admin=RemoteBrokerClient("http://127.0.0.1:18787",keys("admin"))
        val paired=keys("source");val recipient=keys("admin")
        val packet=SignedPacket.seal(byteArrayOf(1),paired.private,recipient.public,DeviceIdentity.fingerprint(recipient.public))
        val id=UUID.randomUUID().toString()
        admin.send(code("admin"),packet,UUID.randomUUID().toString())
        source.send(code("admin"),packet,id)
        val received=admin.poll(listOf(code("source")))
        assertEquals("Only locally paired senders may be exposed",listOf(id),received.map {it.requestId})
        admin.acknowledge(received.single())
    }

    @Test fun remoteHelpReceiptAndAcceptanceAreConfirmedBySource():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"remote-help-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val sourceContext=isolated("source");val adminContext=isolated("admin")
        val password="synthetic-fixture-password"
        DeviceIdentity(sourceContext).recover(br.com.lembrei.domain.RecoveryCrypto.seal(identityBytes("source"),password.toCharArray()),password.toCharArray())
        DeviceIdentity(adminContext).recover(br.com.lembrei.domain.RecoveryCrypto.seal(identityBytes("admin"),password.toCharArray()),password.toCharArray())
        DeviceProfileStore(sourceContext).select(DeviceRole.USER)
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        var server:Job?=null
        try {
            FamilyStore(sourceContext).grant("Synthetic",code("admin"))
            val call=HelpStore(sourceContext,db).create()
            val handler=AuthenticatedPacketHandler(sourceContext,db,allowBackup=false)
            val session=RemoteSession(RemoteBrokerClient("http://127.0.0.1:18787",keys("source")))
            server=launch(Dispatchers.IO) {while(isActive) {session.serveOnce(listOf(code("admin")),handler::handle);delay(100)}}
            val client=RemoteHelpClient(adminContext,"http://127.0.0.1:18787")
            assertEquals(call.id,client.poll(code("source")).single().id)
            assertEquals("QUEUED",db.help().call(call.id)!!.state)
            assertEquals("DELIVERED",client.received(code("source"),call.id).state)
            assertEquals("ACCEPTED",client.accept(code("source"),call.id).state)
            assertEquals(DeviceIdentity(adminContext).id(),db.help().call(call.id)!!.acceptedBy)
            assertEquals("RESOLVED",client.resolve(code("source"),call.id).state)
        } finally {server?.cancelAndJoin();db.close();root.deleteRecursively()}
    }

    @Test fun durableOutboxWaitsForActualRemoteAuthorityAcknowledgement():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val previousRole=DeviceProfileStore(base).flow.first().role
        val root=File(base.cacheDir,"remote-command-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val sourceContext=isolated("source");val adminContext=isolated("admin")
        // Fixture identities remain test-only, wrapped with the real Android identity persistence.
        val sourceIdentity=DeviceIdentity(sourceContext);val adminIdentity=DeviceIdentity(adminContext)
        sourceIdentity.recover(br.com.lembrei.domain.RecoveryCrypto.seal(identityBytes("source"),"synthetic-fixture-password".toCharArray()),"synthetic-fixture-password".toCharArray())
        adminIdentity.recover(br.com.lembrei.domain.RecoveryCrypto.seal(identityBytes("admin"),"synthetic-fixture-password".toCharArray()),"synthetic-fixture-password".toCharArray())
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val adminDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            DeviceProfileStore(base).select(DeviceRole.USER)
            val epoch=UUID.randomUUID().toString()
            sourceDb.sync().save(SourceDataset(epoch=epoch))
            adminDb.sync().save(CacheSource(sourceCode=code("source"),epoch=epoch,snapshotAt=1,receivedAt=1))
            val row=Reminder(id="remote-${UUID.randomUUID()}",title="Original",at=1000)
            sourceDb.records().saveReminder(row)
            FamilyStore(sourceContext).grant("Synthetic",code("admin"))
            val store=SyncOutboxStore(adminContext,adminDb)
            val command=store.queueReminderUpdate(code("source"),row,"Alterado remotamente","")
            val memory=MemoryRecord(title="Objeto original",path="fixture.pcm",transcript="Texto original",createdAt=123)
            sourceDb.records().saveMemory(memory)
            sourceDb.records().savePreferences(PortablePreferences())
            sourceDb.help().save(HelpSettings())
            val snapshot=SourceSettingsSnapshot(sourceCode=code("source"),epoch=epoch,snapshotAt=1,voice=false,images=true,largeText=false,
                preferencesRevision=1,helpTimeoutMs=120_000,helpRevision=1)
            adminDb.sync().save(snapshot)
            val label=store.queueMemoryLabelUpdate(code("source"),memory,"Nome revisado")
            val preferences=store.queueSourcePreferencesUpdate(code("source"),snapshot,Preferences(true,false,true))
            val timeout=store.queueHelpTimeoutUpdate(code("source"),snapshot,60_000)
            store.sendRemote("http://127.0.0.1:18787",code("source"))
            assertEquals("PENDING",adminDb.sync().outgoing(command.id)!!.status)
            val receiver=RemoteSession(RemoteBrokerClient("http://127.0.0.1:18787",keys("source")))
            val handler=AuthenticatedPacketHandler(sourceContext,sourceDb,allowBackup=false)
            receiver.serveOnce(listOf(code("admin")),handler::handle)
            store.checkRemote("http://127.0.0.1:18787",code("source"))
            assertEquals("ACK_APPLIED",adminDb.sync().outgoing(command.id)!!.status)
            assertEquals("Alterado remotamente",sourceDb.records().reminder(row.id)!!.title)
            for(queued in listOf(label,preferences,timeout))assertEquals("ACK_APPLIED",adminDb.sync().outgoing(queued.id)!!.status)
            assertEquals(memory.copy(title="Nome revisado",revision=2),sourceDb.records().memory(memory.id))
            assertEquals(PortablePreferences(voice=true,images=false,largeText=true,revision=2),sourceDb.records().currentPreferences())
            assertEquals(HelpSettings(timeoutMs=60_000,revision=2),sourceDb.help().settings())
        } finally {
            sourceDb.close();adminDb.close();root.deleteRecursively()
            if(previousRole==null)base.deviceProfile.edit {it.clear()} else DeviceProfileStore(base).select(previousRole)
        }
    }
    private fun identityBytes(name:String)=JSONObject().put("public",code(name))
        .put("private",fixture.getJSONObject(name).getString("private")).toString().toByteArray()

    @Test fun actualNodeBrokerRelaysEncryptedRequestAndCorrelatedResponse() {
        val source=keys("source");val admin=keys("admin")
        val sender=RemoteSession(RemoteBrokerClient("http://127.0.0.1:18787",admin))
        val receiver=RemoteSession(RemoteBrokerClient("http://127.0.0.1:18787",source))
        val id=UUID.randomUUID().toString()
        val plain="synthetic-command:$id".toByteArray()
        val packet=SignedPacket.seal(plain,admin.private,source.public,DeviceIdentity.fingerprint(source.public))
        assertEquals("QUEUED_NOT_DELIVERED",sender.sendRequest(code("source"),packet,id))
        assertNull("Broker enqueue is not an application response",sender.peekResponse(code("source"),id))
        assertEquals(1,receiver.serveOnce(listOf(code("admin"))) {actor,received ->
            assertEquals(DeviceIdentity.fingerprint(admin.public),actor)
            assertArrayEquals(plain,SignedPacket.open(received,admin.public,source.private,DeviceIdentity.fingerprint(source.public)))
            SignedPacket.seal("ACK:$id".toByteArray(),source.private,admin.public,DeviceIdentity.fingerprint(admin.public))
        })
        assertNull("A different request must not consume this response",sender.peekResponse(code("source"),UUID.randomUUID().toString()))
        val response=checkNotNull(sender.peekResponse(code("source"),id))
        assertEquals("ACK:$id",SignedPacket.open(response.packet,source.public,admin.private,DeviceIdentity.fingerprint(admin.public)).toString(Charsets.UTF_8))
        sender.acknowledgeResponse(response)
        assertNull(sender.peekResponse(code("source"),id))
        assertEquals(0,receiver.serveOnce(listOf(code("admin"))) {_,_->error("Already acknowledged")})
    }

    @Test fun brokerClientRefusesInsecureExternalEndpointsAndUnverifiedMessages() {
        val source=keys("source");val admin=keys("admin")
        val packet=SignedPacket.seal(byteArrayOf(1),admin.private,source.public,DeviceIdentity.fingerprint(source.public))
        assertTrue(runCatching {RemoteBrokerClient("http://example.com",admin).send(code("source"),packet,UUID.randomUUID().toString())}.isFailure)
        val sender=RemoteBrokerClient("http://127.0.0.1:18787",admin)
        val receiver=RemoteBrokerClient("http://127.0.0.1:18787",source)
        val id=UUID.randomUUID().toString()
        sender.send(code("source"),packet,id)
        assertTrue("A broker registration cannot substitute for local pairing trust",receiver.poll(emptyList()).isEmpty())
        sender.send(code("source"),packet,id)
        val received=receiver.poll(listOf(code("admin"))).single {it.requestId==id}
        receiver.acknowledge(received)
    }
}
