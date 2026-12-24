package com.astracode.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.astracode.connectors.AstraOfflineNetwork
import kotlinx.coroutines.*
import java.util.UUID

/** Bounded service-type discovery only, no automatic connection, resolver, or public scan. */
internal suspend fun advancedLanDiscovery(context:Context,serviceType:String):List<String>{
    require(serviceType in setOf("_http._tcp.","_https._tcp.","_ssh._tcp.","_adb-tls-connect._tcp."))
    val manager=context.getSystemService(Context.NSD_SERVICE) as NsdManager
    val found=linkedSetOf<String>()
    val start=CompletableDeferred<Unit>()
    val stopped=CompletableDeferred<Unit>()
    val lease=AstraOfflineNetwork.beginExternal()
    val listener=object:NsdManager.DiscoveryListener{
        override fun onDiscoveryStarted(type:String){start.complete(Unit)}
        override fun onStartDiscoveryFailed(type:String,errorCode:Int){
            start.completeExceptionally(IllegalStateException("LAN discovery unavailable (Android code "+errorCode+")."))
            lease.close();stopped.complete(Unit)
        }
        override fun onStopDiscoveryFailed(type:String,errorCode:Int){}
        override fun onDiscoveryStopped(type:String){lease.close();stopped.complete(Unit)}
        override fun onServiceFound(service:NsdServiceInfo){
            synchronized(found){if(found.size<40)found+=cleaned(service.serviceName).replace(Regex("[\\r\\n\\t]")," ").take(120)}
        }
        override fun onServiceLost(service:NsdServiceInfo){}
    }
    var requested=false
    try{
        manager.discoverServices(serviceType,NsdManager.PROTOCOL_DNS_SD,listener)
        requested=true
        withTimeout(4000){start.await()}
        delay(4000)
        return synchronized(found){found.toList().sorted()}
    }finally{
        if(!requested)lease.close()
        else if(!stopped.isCompleted)withContext(NonCancellable){
            // Keep the process-wide network lease until Android confirms stopped. If stop
            // fails twice, report the uncertainty and block switching to AstraOffline until
            // Android later confirms closure (or this app process is restarted).
            runCatching{manager.stopServiceDiscovery(listener)}
            if(withTimeoutOrNull(2000){stopped.await()}==null){
                runCatching{manager.stopServiceDiscovery(listener)}
                check(withTimeoutOrNull(2000){stopped.await()}!=null){"Android did not confirm LAN discovery stopped. Restart AstraCode before enabling strict offline mode."}
            }
        }
    }
}

internal fun advancedCertificateId()=UUID.randomUUID().toString().replace("-","")
private fun checkedCertificateId(id:String)=id.also{require(it.matches(Regex("[a-f0-9]{32}")))}
/** A standalone local development key, not an APK signing key or application-wide trust authority. */
internal fun advancedTlsInspect(id:String,pem:Boolean=false):String{
    val exact=checkedCertificateId(id)
    return "set -eu\n"+
        "root=\"\$HOME/.astracode-dev-certs\"\n"+
        "test -d \"\$root\" && test ! -L \"\$root\"\n"+
        "dir=\"\$root/"+exact+"\"\n"+
        "test -d \"\$dir\" && test ! -L \"\$dir\" && test -f \"\$dir/cert.pem\" && test ! -L \"\$dir/cert.pem\"\n"+
        "openssl x509 -in \"\$dir/cert.pem\" "+(if(pem)"-outform PEM" else "-noout -subject -dates -fingerprint -sha256 -ext subjectAltName")
}
internal fun advancedTlsCreate(id:String,host:String):String{
    val exact=checkedCertificateId(id)
    // The only DNS subject is localhost, and extra subjects must be exact private LAN IPv4 literals.
    val target=AdvancedNetTarget("https",host,443,"/")
    val san="subjectAltName=DNS:localhost,IP:127.0.0.1"+(if(target.loopback)"" else ",IP:"+target.host)
    return "set -eu\numask 077\ncommand -v openssl >/dev/null\n"+
        "root=\"\$HOME/.astracode-dev-certs\"\n"+
        "test ! -L \"\$root\"\nif [ ! -d \"\$root\" ]; then mkdir \"\$root\"; fi\n"+
        "dir=\"\$root/"+exact+"\"\nmkdir \"\$dir\"\n"+
        "trap 'rm -f \"\$dir/key.pem\" \"\$dir/cert.pem\"; rmdir \"\$dir\" 2>/dev/null || true' EXIT\n"+
        "openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj '/CN=localhost' -addext "+shellQuote(san)+
        " -keyout \"\$dir/key.pem\" -out \"\$dir/cert.pem\" >/dev/null 2>&1\n"+
        "chmod 600 \"\$dir/key.pem\"\nopenssl x509 -in \"\$dir/cert.pem\" -noout -subject -dates -fingerprint -sha256 -ext subjectAltName\n"+
        "openssl verify -CAfile \"\$dir/cert.pem\" \"\$dir/cert.pem\"\ntrap - EXIT"
}
internal fun advancedTlsPublicPem(raw:String):String{
    val pattern=Regex("-----BEGIN CERTIFICATE-----\\s+[A-Za-z0-9+/=\\r\\n]+-----END CERTIFICATE-----")
    val exact=requireNotNull(pattern.find(raw)){"Public certificate output unavailable."}.value+"\n"
    require(exact.length<16384&&"PRIVATE KEY" !in raw)
    val certificate=java.security.cert.CertificateFactory.getInstance("X.509")
        .generateCertificate(exact.byteInputStream()) as java.security.cert.X509Certificate
    certificate.checkValidity()
    require(certificate.subjectAlternativeNames?.any{it[0]==7&&it[1]=="127.0.0.1"}==true){"Loopback certificate SAN unavailable."}
    certificate.verify(certificate.publicKey)
    return exact
}

internal fun advancedTlsRemove(id:String):String{
    val exact=checkedCertificateId(id)
    return "set -eu\nroot=\"\$HOME/.astracode-dev-certs\"\n"+
        "test -d \"\$root\" && test ! -L \"\$root\"\n"+
        "dir=\"\$root/"+exact+"\"\n"+
        "test -d \"\$dir\" && test ! -L \"\$dir\" && test -f \"\$dir/key.pem\" && test ! -L \"\$dir/key.pem\" && test -f \"\$dir/cert.pem\" && test ! -L \"\$dir/cert.pem\"\n"+
        "test \"\$(find \"\$dir\" -mindepth 1 -maxdepth 1 | wc -l)\" -eq 2\n"+
        "rm -- \"\$dir/key.pem\" \"\$dir/cert.pem\"\nrmdir -- \"\$dir\""
}
