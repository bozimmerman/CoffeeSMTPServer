package com.planet_ink.coffee_smtp.tests;

import java.io.*;
import java.net.*;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

import com.planet_ink.coffee_smtp.backend.FileMailStore;
import com.planet_ink.coffee_smtp.interfaces.MailMessage;
import com.planet_ink.coffee_smtp.interfaces.MailStore;
import com.planet_ink.coffee_smtp.server.MailServer;
import com.planet_ink.coffee_smtp.util.MailServerConfig;
import com.planet_ink.coffee_smtp.util.SNIKeyManager;

/*
   Copyright 2005-2026 Bo Zimmerman

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

	   http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
*/
/**
 * A completely self-contained smoke test for the stand-alone
 * CoffeeSMTPServer.  No JUnit required; just run the main
 * method.
 * The test boots its own MailServer instance on a random free
 * port with a temporary mailboxes directory, and does the
 * following:
 * 1. Sends two valid HELO/MAIL/RCPT/DATA/QUIT conversations and
 * expects both messages to arrive in the correct mailbox file
 * with the correct subject and body.
 * 2. Sends a message for an unknown recipient and expects a
 * 5xx rejection.
 * 3. Fills up the mail box to the MAXMSGS setting, and expects
 * the next RCPT to be rejected as MAILBOX_FULL with a
 * transient 452 so that the sender retries.
 * 4. Boots a second server whose MailStore implements the
 * sender filtering hooks: rejects certain senders at MAIL
 * FROM with its own 551 string and a 421-after-3 failures,
 * rejects sender-aware recipients at RCPT TO with its own
 * 553 string, rejects message content at DATA with a custom
 * 552 response, and fails a malformed store response safely
 * back to a server 551.
 * 5. Boots a third server with the test keystore: checks that
 * EHLO advertises STARTTLS, the handshake completes, state
 * is reset per RFC 3207, and mail delivered through the
 * TLS-wrapped session is stored intact.
 * 6. Boots a fourth server with SSLREQUIRED set: plain MAIL
 * FROM gets a 530 without disconnecting, STARTTLS upgrades
 * the same session, and mail then flows.  A fifth server
 * with SSLREQUIRED but no keystore refuses mail entirely.
 * 7. Boots a sixth server with an auth-checking store: AUTH is
 * refused pre-TLS and advertised post-TLS; PLAIN initial-
 * response, LOGIN prompt rounds, repeat-AUTH, cancellation,
 * syntax, and unknown-mechanism replies are checked; three
 * bad logins drop the session with 421; authenticated mail
 * is delivered and stored.
 * 8. Boots a seventh server with a DSN-recording store: EHLO
 * advertises DSN; malformed RET/ENVID/NOTIFY/ORCPT get 501,
 * unknown MAIL parameters still get 502; valid parameters
 * arrive verbatim at the store's deliverDSN hook; a follow-
 * up transaction starts DSN-clean.
 * 9. Boots an eighth plain server for BDAT (RFC 3030): EHLO
 * advertises CHUNKING; chunks without MAIL/RCPT are consumed
 * then 503'd; malformed parameters get 501 without consuming
 * anything; MAIL/RCPT/DATA are refused between chunks; a
 * multi-chunk message is assembled verbatim and stored; and
 * the next transaction starts fresh after LAST.  DATA
 * transactions inside one session are also shown isolated.
 * 10. Boots a ninth server for SMTPUTF8 (RFC 6531): EHLO
 * advertises the extension; non-ASCII addresses are refused
 * with 550 and 553 without the parameter and accepted with
 * it; the flag does not leak into the next transaction; the
 * Received header records UTF8SMTP and the octets survive.
 * 11. Boots a tenth server with the test keystore and
 * REQUIRETLS (RFC 8689): the extension is not advertised on
 * plain sessions and MAIL FROM gets 550 5.7.30; after
 * STARTTLS both work; valued and repeated parameters are
 * refused; a tagged message is delivered intact.
 * Exit code 0 means everything passed.  Anything else means
 * this test failed.
 *
 * @author Bo Zimmerman
 */
public class MailServerTest
{
	/**
	 * A FileMailStore that also checks SMTP AUTH login
	 * credentials: only the zaphod/towel42 login is accepted,
	 * and every rejection returns its own 535 response.
	 */
	private static class AuthStore extends FileMailStore
	{
		public AuthStore(final String mailboxesPath, final String domain)
			throws IOException
		{
			super(mailboxesPath, domain);
		}

		@Override
		public String authorize(final String user, final String password)
		{
			if((user.equals("zaphod"))&&(password.equals("towel42")))
				return null;
			return "535 Not my credentials.";
		}
	}

	/**
	 * Base64-encodes the given string for AUTH negotiations
	 *
	 * @param s the string to encode
	 * @return the base64 encoding
	 */
	private static String b64Encode(final String s)
	{
		return java.util.Base64.getEncoder().encodeToString(s.getBytes());
	}

	/**
	 * A FileMailStore that also records the RFC 3461 DSN
	 * parameters and delivered mail header of the most recent
	 * deliverDSN call, so the test can compare the negotiated
	 * DSN requests against what the store received.
	 */
	private static class DSNStore extends FileMailStore
	{
		public String lastNotify=null;
		public String lastOrcpt=null;
		public String lastRet=null;
		public String lastEnvid=null;
		public String lastHeader=null;

		public DSNStore(final String mailboxesPath, final String domain)
			throws IOException
		{
			super(mailboxesPath, domain);
		}

		@Override
		public String deliverDSN(final String from, final String to, final String rawMessage, final MailMessage message, final String receivedHeader, final String notify, final String orcpt, final String ret, final String envid)
		{
			lastNotify=notify;
			lastOrcpt=orcpt;
			lastRet=ret;
			lastEnvid=envid;
			lastHeader=receivedHeader;
			return super.deliverDSN(from,to,rawMessage,message,receivedHeader,notify,orcpt,ret,envid);
		}
	}

	private static void send(final PrintWriter out, final String cmd)
	{
		out.print(cmd+"\r\n");
		out.flush();
	}

	/**
	 * Reads one socked reply, ending with a line-feed.
	 *
	 * @param in the input stream to read from
	 * @return the trimmed line just read
	 * @throws IOException a socket error
	 */
	private static String getReply(final BufferedReader in) throws IOException
	{
		final StringBuffer data=new StringBuffer("");
		int ch=-1;
		while((ch=in.read())>=0)
		{
			data.append((char)ch);
			if(ch==10)
				break;
		}
		return data.toString().trim();
	}

	/**
	 * Execute the tests
	 *
	 * @param args not used
	 */
	public static void main(final String[] args) throws IOException
	{
		BufferedReader in=null;
		PrintWriter out=null;
		String r;
		final int port;
		try
		{
			final ServerSocket probe=new ServerSocket(0);
			port=probe.getLocalPort();
			probe.close();
		}
		catch(final Exception e)
		{
			System.err.println("FAILED: unable to find a free test port: "+e.getMessage());
			System.exit(1);
			return;
		}
		final String iniPath=buildIni(port);
		final String boxPath=iniPath.replace("mail.ini","mailboxes")+"/tom.mbox";
		try
		{
			final MailServerConfig config=MailServer.initConfig(iniPath);
			final MailServer server=new MailServer("SMTP-TEST",config,new FileMailStore(config.getMailboxesPath(),config.getDomain()));
			server.start();
			while((server.isOK())&&(server.getSMTPPort()<0))
				Thread.sleep(100);
			if(!server.isOK())
				throw new Exception("server did not start");
			final String domain=config.getDomain();
			Thread.sleep(200);

			// 1. two good sends, each its own fresh connection
			final String subj="Subj of highest excellence, will be returned immediately.";
			final String body="Hear ye! Hear ye! Got a lot of buk in your freezer?\nFrom y my_own_test\nFor the finest in mail, use only the best.\n";
			for(int num=0;num<2;num++)
			{
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port))
				{
					in=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String h=getReply(in);
					if(!h.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+h);
					if(num==0)
					{
						sock.getOutputStream().write("NO".getBytes("US-ASCII"));
						sock.getOutputStream().flush();
						Thread.sleep(300);
						sock.getOutputStream().write("OP\r\n".getBytes("US-ASCII"));
						sock.getOutputStream().flush();
						r=getReply(in);
						if(!r.startsWith("250"))
							throw new Exception("expected 250 NOOP from a write split across read polls, got: "+r);
						sock.getOutputStream().write("NOOP\n".getBytes("US-ASCII"));
						sock.getOutputStream().flush();
						r=getReply(in);
						if(!r.startsWith("250"))
							throw new Exception("expected 250 NOOP from a bare-LF terminated line, got: "+r);
					}
					send(out,"HELO myclient.com");
					out.flush();
					r=getReply(in);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 HELO, got: "+r);
					send(out,"MAIL FROM:<from@myclient.com>");
					out.flush();
					r=getReply(in);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 MAIL FROM, got: "+r);
					send(out,"RCPT TO:<tom@"+domain+">");
					out.flush();
					r=getReply(in);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 RCPT TO, got: "+r);
					send(out,"DATA");
					out.flush();
					r=getReply(in);
					if(!r.startsWith("354"))
						throw new Exception("expected 354 DATA, got: "+r);
					if(num==0)
					{
						sock.getOutputStream().write(("Subject: "+subj+"\r\n\r\n"+body.replace("\n","\r\n")+".\r\n").getBytes("UTF-8"));
					}
					else
					{
						// multipart/alternative with html first: the
						// store must prefer the text part
						final String alt="--__altern__\r\nContent-Type: text/html\r\n\r\n<b>html version</b>\r\n"
										+"--__altern__\r\nContent-Type: text/plain\r\n\r\n"
										+body.replace("\n","\r\n")
										+"--__altern__--\r\n.\r\n";
						sock.getOutputStream().write(("Subject: "+subj+"\r\n"
							+"MIME-Version: 1.0\r\n"
							+"Content-Type: multipart/alternative; boundary=\"__altern__\"\r\n\r\n"+alt).getBytes("UTF-8"));
					}
					sock.getOutputStream().flush();
					r=getReply(in);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 after DATA, got: "+r);
					send(out,"QUIT");
					out.flush();
					r=getReply(in);
					if(!r.startsWith("221"))
						throw new Exception("expected 221 QUIT, got: "+r);
				}
			}
			checkBoxFile(boxPath,2,subj,body,false);
			System.out.println("OK: mailbox file contains exactly 2 deliveries with body and subject intact");

			// 2. unknown recipient, own connection
			try(Socket sock=new Socket(InetAddress.getLocalHost(),port))
			{
				in=new BufferedReader(new InputStreamReader(sock.getInputStream()));
				out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
				getReply(in);
				send(out,"MAIL FROM:<other@myclient.com>");
				out.flush();
				r=getReply(in);
				if(!r.startsWith("250"))
					throw new Exception("expected 250 MAIL FROM, got: "+r);
				send(out,"RCPT TO:<nobody@nothere.com>");
				out.flush();
				r=getReply(in);
				if(!r.startsWith("5"))
					throw new Exception("expected 5xx rejection of unknown user, got: "+r);
				send(out,"QUIT");
				out.flush();
			}
			System.out.println("OK: mail to unknown remote users rejected");

			// 2b. an attachment message gets the store's own 552, and
			// the box remains exactly as it was
			try(Socket sock=new Socket(InetAddress.getLocalHost(),port))
			{
				in=new BufferedReader(new InputStreamReader(sock.getInputStream()));
				out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
				getReply(in);
				send(out,"HELO myclient.com");
				out.flush();
				getReply(in);
				send(out,"MAIL FROM:<from@myclient.com>");
				out.flush();
				getReply(in);
				send(out,"RCPT TO:<tom@"+domain+">");
				out.flush();
				getReply(in);
				send(out,"DATA");
				out.flush();
				r=getReply(in);
				if(!r.startsWith("354"))
					throw new Exception("expected 354 DATA, got: "+r);
				final String att="--__mix__\r\nContent-Type: text/plain\r\n\r\nsee the attachment\r\n"
								+"--__mix__\r\nContent-Type: application/pdf; name=\"book.pdf\"\r\n"
								+"Content-Disposition: attachment; filename=\"book.pdf\"\r\n\r\n"
								+"%PDF-1.4 ignore me\r\n"
								+"--__mix__--\r\n.\r\n";
				sock.getOutputStream().write(("Subject: attachment test\r\n"
					+"MIME-Version: 1.0\r\n"
					+"Content-Type: multipart/mixed; boundary=\"__mix__\"\r\n\r\n"+att).getBytes("UTF-8"));
				sock.getOutputStream().flush();
				r=getReply(in);
				if(!r.startsWith("552"))
					throw new Exception("expected store 552 rejection of attachments, got: "+r);
			}
			System.out.println("OK: attachment messages rejected by the store with 552");

			// 3. fill it up to MAXMSGS, and expect a rejection
			for(int num=2;num<4;num++)
			{
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port))
				{
					in=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					getReply(in);
					send(out,"HELO myclient.com");
					out.flush();
					getReply(in);
					send(out,"MAIL FROM:<from@myclient.com>");
					out.flush();
					getReply(in);
					send(out,"RCPT TO:<tom@"+domain+">");
					out.flush();
					r=getReply(in);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 RCPT TO #"+num+", got: "+r);
					send(out,"DATA");
					out.flush();
					r=getReply(in);
					if(!r.startsWith("354"))
						throw new Exception("expected 354 DATA #"+num+", got: "+r);
					send(out,"Subject: filler #"+num);
					send(out,"");
					send(out,"filler message number "+num);
					send(out,".");
					out.flush();
					r=getReply(in);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 after DATA #"+num+", got: "+r);
				}
			}
			checkBoxFile(boxPath,4,subj,body,false);
			try(Socket sock=new Socket(InetAddress.getLocalHost(),port))
			{
				in=new BufferedReader(new InputStreamReader(sock.getInputStream()));
				out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
				getReply(in);
				send(out,"HELO myclient.com");
				out.flush();
				getReply(in);
				send(out,"MAIL FROM:<from@myclient.com>");
				out.flush();
				getReply(in);
				send(out,"RCPT TO:<tom@"+domain+">");
				out.flush();
				r=getReply(in);
				if(!r.startsWith("452"))
					throw new Exception("expected 452 MAILBOX FULL, got: "+r);
				send(out,"QUIT");
				out.flush();
			}
			System.out.println("OK: full mailboxes rejected with 452");
			System.out.println("OK: mailbox file contains exactly 4 messages after fill-up");

			server.shutdown();
			System.out.println("OK: mail server shut down politely");

			// 4. boot a second server with a hook-implementing store
			BufferedReader retryIn=null;
			PrintWriter retryOut=null;
			final int port2;
			final ServerSocket probe2=new ServerSocket(0);
			port2=probe2.getLocalPort();
			probe2.close();
			final String ini2Path=buildIni(port2);
			try
			{
				final MailServerConfig config2=MailServer.initConfig(ini2Path);
				final MailServer server2=new MailServer("SMTP-TEST2",config2,new FilterStore());
				server2.start();
				while((server2.isOK())&&(server2.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server2.isOK())
					throw new Exception("filter test server did not start");
				final String domain2=config2.getDomain();
				System.out.println("OK: filtered mail server running on port "+port2);

				// 4a. malformed store response fails safe to 551, a
				// store-rejected sender gets the store's own 551
				// string, and a third failure disconnects with 421
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port2))
				{
					retryIn=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					retryOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					getReply(retryIn);
					send(retryOut,"MAIL FROM:<bad@format.net>");
					retryOut.flush();
					r=getReply(retryIn);
					if(!r.startsWith("551"))
						throw new Exception("expected fail-safe 551 for malformed store response, got: "+r);
				}
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port2))
				{
					retryIn=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					retryOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					getReply(retryIn);
					for(int i=0;i<2;i++)
					{
						send(retryOut,"MAIL FROM:<evil@villains.com>");
						retryOut.flush();
						r=getReply(retryIn);
						if(!r.startsWith("551"))
							throw new Exception("expected 551 bad sender #"+i+", got: "+r);
					}
					send(retryOut,"MAIL FROM:<evil@villains.com>");
					retryOut.flush();
					r=getReply(retryIn);
					if(!r.startsWith("421"))
						throw new Exception("expected 421 after 3 bad senders, got: "+r);
				}
				System.out.println("OK: unpermitted senders got 551, and 421 after three strikes");

				// 4b. sender-aware recipient filtering
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port2))
				{
					retryIn=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					retryOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					getReply(retryIn);
					send(retryOut,"HELO myclient.com");
					retryOut.flush();
					getReply(retryIn);
					// this server has no SSLKEYSTOREPATH, so STARTTLS must be refused
					send(retryOut,"STARTTLS");
					retryOut.flush();
					r=getReply(retryIn);
					if(!r.startsWith("454"))
						throw new Exception("expected 454 refusal of STARTTLS without keystore, got: "+r);
					send(retryOut,"MAIL FROM:<pest@villains.com>");
					retryOut.flush();
					r=getReply(retryIn);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 MAIL FROM pest, got: "+r);
					send(retryOut,"RCPT TO:<target@"+domain2+">");
					retryOut.flush();
					r=getReply(retryIn);
					if(!r.startsWith("553"))
						throw new Exception("expected 553 sender-aware recipient rejection, got: "+r);
				}
				System.out.println("OK: sender-aware recipient filtering rejected with 553");

				// 4c. content rejection with a custom response
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port2))
				{
					retryIn=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					retryOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					getReply(retryIn);
					send(retryOut,"HELO myclient.com");
					retryOut.flush();
					getReply(retryIn);
					send(retryOut,"MAIL FROM:<good@citizens.com>");
					retryOut.flush();
					getReply(retryIn);
					send(retryOut,"RCPT TO:<target@"+domain2+">");
					retryOut.flush();
					r=getReply(retryIn);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 RCPT TO target, got: "+r);
					send(retryOut,"DATA");
					retryOut.flush();
					r=getReply(retryIn);
					if(!r.startsWith("354"))
						throw new Exception("expected 354 DATA, got: "+r);
					send(retryOut,"Subject: SPAM and eggs");
					send(retryOut,"");
					send(retryOut,"eat it raw");
					send(retryOut,".");
					retryOut.flush();
					r=getReply(retryIn);
					if(!r.startsWith("552"))
						throw new Exception("expected custom 552 content rejection, got: "+r);
					send(retryOut,"QUIT");
					retryOut.flush();
				}
				System.out.println("OK: store-provided custom 552 response delivered at end of DATA");

				server2.shutdown();
				System.out.println("OK: filtered mail server shut down politely");
			}
			finally
			{
				if(retryIn!=null)
				{
					try{ retryIn.close(); }catch(final Exception x){}
				}
				if(retryOut!=null) retryOut.close();
			}

			// 5. STARTTLS: a third server with the test keystore
			final int port3;
			final ServerSocket probe3=new ServerSocket(0);
			port3=probe3.getLocalPort();
			probe3.close();
			final String ini3Path=buildTLSIni(port3);
			final MailServerConfig config3=MailServer.initConfig(ini3Path);
			final String box3Path=ini3Path.replace("mail.ini","mailboxes")+"/tom.mbox";
			BufferedReader tlsIn=null;
			PrintWriter tlsOut=null;
			SSLSocket tlsSock=null;
			try
			{
				final MailServer server3=new MailServer("SMTP-TEST3",config3,new FileMailStore(config3.getMailboxesPath(),config3.getDomain()));
				server3.start();
				while((server3.isOK())&&(server3.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server3.isOK())
					throw new Exception("tls test server did not start");
				final String domain3=config3.getDomain();
				System.out.println("OK: tls-capable mail server running on port "+port3);

				// 5a. EHLO must advertise STARTTLS, and the handshake works
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port3))
				{
					tlsIn=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					tlsOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String h=getReply(tlsIn);
					if(!h.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+h);
					send(tlsOut,"EHLO myclient.com");
					tlsOut.flush();
					final StringBuilder ehlo=new StringBuilder("");
					do
					{
						r=getReply(tlsIn);
						ehlo.append(r).append('\n');
					}
					while(r.startsWith("250-"));
					if(ehlo.indexOf("STARTTLS")<0)
						throw new Exception("expected STARTTLS in EHLO, got: "+ehlo);
					send(tlsOut,"STARTTLS");
					tlsOut.flush();
					r=getReply(tlsIn);
					if(!r.startsWith("220"))
						throw new Exception("expected 220 ready to start TLS, got: "+r);
					// reflect the socket into TLS, client mode, trusting the test cert
					tlsSock=tlsWrap(sock);
					tlsIn=new BufferedReader(new InputStreamReader(tlsSock.getInputStream()));
					tlsOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(tlsSock.getOutputStream())));
					System.out.println("OK: TLS handshake completed after STARTTLS");

					// 5b. state was reset: EHLO again (drain the whole multi-line
					// response), then send mail safely
					send(tlsOut,"EHLO myclient.com");
					tlsOut.flush();
					do
					{
						r=getReply(tlsIn);
					}
					while(r.startsWith("250-"));
					if(!r.startsWith("250"))
						throw new Exception("expected 250 EHLO over TLS, got: "+r);
					send(tlsOut,"MAIL FROM:<from@myclient.com>");
					tlsOut.flush();
					r=getReply(tlsIn);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 MAIL FROM over TLS, got: "+r);
					send(tlsOut,"RCPT TO:<tom@"+domain3+">");
					tlsOut.flush();
					r=getReply(tlsIn);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 RCPT TO over TLS, got: "+r);
					send(tlsOut,"DATA");
					tlsOut.flush();
					r=getReply(tlsIn);
					if(!r.startsWith("354"))
						throw new Exception("expected 354 DATA over TLS, got: "+r);
					send(tlsOut,"Subject: "+subj);
					send(tlsOut,"");
					send(tlsOut,"This secret came over TLS.");
					send(tlsOut,".");
					tlsOut.flush();
					r=getReply(tlsIn);
					if(!r.startsWith("250"))
						throw new Exception("expected 250 after DATA over TLS, got: "+r);
					send(tlsOut,"QUIT");
					tlsOut.flush();
				}
				// give the final byte a beat to flush, then confirm the delivery
				for(int i=0;(i<20)&&(!new File(box3Path).exists());i++)
					Thread.sleep(100);
				checkBoxFile(box3Path,1,subj,"This secret came over TLS.",false);
				System.out.println("OK: mail delivered over TLS stored intact");

				server3.shutdown();
				System.out.println("OK: tls-capable mail server shut down politely");
			}
			finally
			{
				if(tlsIn!=null)
				{
					try{ tlsIn.close(); }catch(final Exception x){}
				}
				if(tlsOut!=null) tlsOut.close();
				if(tlsSock!=null)
				{
					try{ tlsSock.close(); }catch(final Exception x){}
				}
			}

			// 6. SSLREQUIRED: a fourth server with the test keystore
			//    AND mail refused on plain sessions
			final int port4;
			final ServerSocket probe4=new ServerSocket(0);
			port4=probe4.getLocalPort();
			probe4.close();
			final String ini4Path=buildIni(port4, true, true);
			final MailServerConfig config4=MailServer.initConfig(ini4Path);
			final String box4Path=ini4Path.replace("mail.ini","mailboxes")+"/tom.mbox";
			final String subj6="TLS required works";
			BufferedReader sec6In=null;
			PrintWriter sec6Out=null;
			SSLSocket sec6Sock=null;
			try
			{
				final MailServer server4=new MailServer("SMTP-TEST4",config4,new FileMailStore(config4.getMailboxesPath(),config4.getDomain()));
				server4.start();
				while((server4.isOK())&&(server4.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server4.isOK())
					throw new Exception("ssl-required test server did not start");
				System.out.println("OK: ssl-required mail server running on port "+port4);

				// 6a. MAIL FROM must get a 530 on the plain session, but the
				//     session lives on, EHLO still advertises STARTTLS, and
				//     upgrading in the same session lets the mail through
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port4))
				{
					sec6In=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					sec6Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String r6=getReply(sec6In);
					if(!r6.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+r);
					send(sec6Out,"EHLO myclient.com");
					sec6Out.flush();
					final StringBuilder ehlo6=new StringBuilder("");
					do
					{
						r6=getReply(sec6In);
						ehlo6.append(r6).append('\n');
					}
					while(r6.startsWith("250-"));
					if(ehlo6.indexOf("STARTTLS")<0)
						throw new Exception("expected STARTTLS advertised on ssl-required EHLO, got: "+ehlo6);
					send(sec6Out,"MAIL FROM:<from@myclient.com>");
					sec6Out.flush();
					r6=getReply(sec6In);
					if(!r6.startsWith("530 Must issue a STARTTLS command first"))
						throw new Exception("expected 530 on plain MAIL under SSLREQUIRED, got: "+r6);
					send(sec6Out,"STARTTLS");
					sec6Out.flush();
					r6=getReply(sec6In);
					if(!r6.startsWith("220"))
						throw new Exception("expected 220 ready to start TLS, got: "+r6);
					sec6Sock=tlsWrap(sock);
					sec6In=new BufferedReader(new InputStreamReader(sec6Sock.getInputStream()));
					sec6Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sec6Sock.getOutputStream())));
					System.out.println("OK: TLS handshake completed after refused plain MAIL");

					// after the upgrade and the RFC 3207 state reset, mail flows
					send(sec6Out,"EHLO myclient.com");
					sec6Out.flush();
					do
					{
						r6=getReply(sec6In);
					}
					while(r6.startsWith("250-"));
					if(!r6.startsWith("250"))
						throw new Exception("expected 250 EHLO over TLS, got: "+r6);
					send(sec6Out,"MAIL FROM:<from@myclient.com>");
					sec6Out.flush();
					r6=getReply(sec6In);
					if(!r6.startsWith("250"))
						throw new Exception("expected 250 MAIL FROM over TLS after STARTTLS, got: "+r6);
					send(sec6Out,"RCPT TO:<tom@"+config4.getDomain()+">");
					sec6Out.flush();
					r6=getReply(sec6In);
					if(!r6.startsWith("250"))
						throw new Exception("expected 250 RCPT TO over TLS, got: "+r6);
					send(sec6Out,"DATA");
					sec6Out.flush();
					r6=getReply(sec6In);
					if(!r6.startsWith("354"))
						throw new Exception("expected 354 DATA over TLS, got: "+r6);
					send(sec6Out,"Subject: "+subj6);
					send(sec6Out,"");
					send(sec6Out,"This secret came over required TLS.");
					send(sec6Out,".");
					sec6Out.flush();
					r6=getReply(sec6In);
					if(!r6.startsWith("250"))
						throw new Exception("expected 250 after DATA over TLS, got: "+r6);
					send(sec6Out,"QUIT");
					sec6Out.flush();
				}
				for(int i=0;(i<20)&&(!new File(box4Path).exists());i++)
					Thread.sleep(100);
				checkBoxFile(box4Path,1,subj6,"This secret came over required TLS.",false);
				System.out.println("OK: mail delivered over required TLS stored intact");

				server4.shutdown();
				System.out.println("OK: ssl-required mail server shut down politely");
			}
			finally
			{
				if(sec6In!=null)
				{
					try{ sec6In.close(); }catch(final Exception x){}
				}
				if(sec6Out!=null) sec6Out.close();
				if(sec6Sock!=null)
				{
					try{ sec6Sock.close(); }catch(final Exception x){}
				}
			}

			// 6b. SSLREQUIRED without a keystore: mail is refused, and
			//     STARTTLS must NOT be advertised
			final int port5;
			final ServerSocket probe5=new ServerSocket(0);
			port5=probe5.getLocalPort();
			probe5.close();
			final String ini5Path=buildIni(port5, false, true);
			final MailServerConfig config5=MailServer.initConfig(ini5Path);
			BufferedReader sec7In=null;
			PrintWriter sec7Out=null;
			try
			{
				final MailServer server5=new MailServer("SMTP-TEST5",config5,new FileMailStore(config5.getMailboxesPath(),config5.getDomain()));
				server5.start();
				while((server5.isOK())&&(server5.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server5.isOK())
					throw new Exception("ssl-required no-keystore test server did not start");
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port5))
				{
					sec7In=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					sec7Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String r7=getReply(sec7In);
					if(!r7.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+r7);
					send(sec7Out,"EHLO myclient.com");
					sec7Out.flush();
					final StringBuilder ehlo5=new StringBuilder("");
					do
					{
						r7=getReply(sec7In);
						ehlo5.append(r7).append('\n');
					}
					while(r7.startsWith("250-"));
					if(ehlo5.indexOf("STARTTLS")>=0)
						throw new Exception("did not expect STARTTLS advertised without a keystore, got: "+ehlo5);
					send(sec7Out,"MAIL FROM:<from@myclient.com>");
					sec7Out.flush();
					r7=getReply(sec7In);
					if(!r7.startsWith("530 TLS is required."))
						throw new Exception("expected 530 TLS is required. without a keystore, got: "+r7);
					send(sec7Out,"QUIT");
					sec7Out.flush();
				}
				server5.shutdown();
				System.out.println("OK: ssl-required without keystore refused mail with 530 and shut down politely");
			}
			finally
			{
				if(sec7In!=null)
				{
					try{ sec7In.close(); }catch(final Exception x){}
				}
				if(sec7Out!=null) sec7Out.close();
			}

			// 7. AUTH: a sixth server with an auth-checking store
			final int port6;
			final ServerSocket probe6=new ServerSocket(0);
			port6=probe6.getLocalPort();
			probe6.close();
			final String ini6Path=buildIni(port6, true, false);
			final MailServerConfig config6=MailServer.initConfig(ini6Path);
			final String box6Path=ini6Path.replace("mail.ini","mailboxes")+"/tom.mbox";
			final String subj7="AUTH delivered mail";
			BufferedReader d7In=null;
			PrintWriter d7Out=null;
			SSLSocket d7Sock=null;
			try
			{
				final MailServer server6=new MailServer("SMTP-TEST6",config6,new AuthStore(config6.getMailboxesPath(),config6.getDomain()));
				server6.start();
				while((server6.isOK())&&(server6.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server6.isOK())
					throw new Exception("auth test server did not start");
				final String domain6=config6.getDomain();
				System.out.println("OK: auth-enabled mail server running on port "+port6);

				// 7a. plain session: no AUTH advertised, and the command answers 530
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port6))
				{
					d7In=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					d7Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String r7=getReply(d7In);
					if(!r7.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+r7);
					send(d7Out,"EHLO myclient.com");
					d7Out.flush();
					final StringBuilder ehlo7=new StringBuilder("");
					do
					{
						r7=getReply(d7In);
						ehlo7.append(r7).append('\n');
					}
					while(r7.startsWith("250-"));
					if(ehlo7.indexOf("AUTH ")>=0)
						throw new Exception("did not expect AUTH advertised on a plain EHLO, got: "+ehlo7);
					send(d7Out,"AUTH PLAIN "+b64Encode("\0zaphod\0towel42"));
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("530 Must issue a STARTTLS command first"))
						throw new Exception("expected 530 on plain AUTH, got: "+r7);
					send(d7Out,"QUIT");
					d7Out.flush();
				}

				// 7b. upgraded session: PLAIN initial-response, wrong and right creds,
				//     already-authenticated 503, then authenticated delivery
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port6))
				{
					d7In=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					d7Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String r7=getReply(d7In);
					if(!r7.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+r7);
					send(d7Out,"EHLO myclient.com");
					d7Out.flush();
					do
					{
						r7=getReply(d7In);
					}
					while(r7.startsWith("250-"));
					send(d7Out,"STARTTLS");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("220"))
						throw new Exception("expected 220 ready to start TLS, got: "+r7);
					d7Sock=tlsWrap(sock);
					d7In=new BufferedReader(new InputStreamReader(d7Sock.getInputStream()));
					d7Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(d7Sock.getOutputStream())));
					send(d7Out,"EHLO myclient.com");
					d7Out.flush();
					final StringBuilder ehlo7=new StringBuilder("");
					do
					{
						r7=getReply(d7In);
						ehlo7.append(r7).append('\n');
					}
					while(r7.startsWith("250-"));
					if(ehlo7.indexOf("AUTH LOGIN PLAIN")<0)
						throw new Exception("expected AUTH LOGIN PLAIN on TLS EHLO, got: "+ehlo7);
					System.out.println("OK: EHLO advertises AUTH only on TLS sessions");

					send(d7Out,"AUTH PLAIN "+b64Encode("\0zaphod\0wrongpw"));
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("535 Not my credentials."))
						throw new Exception("expected store 535 on bad AUTH creds, got: "+r7);
					System.out.println("OK: bad PLAIN credentials rejected with the store response");

					send(d7Out,"AUTH PLAIN "+b64Encode("\0zaphod\0towel42"));
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("235"))
						throw new Exception("expected 235 AUTH success, got: "+r7);
					send(d7Out,"AUTH PLAIN "+b64Encode("\0zaphod\0towel42"));
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("503 Already authenticated"))
						throw new Exception("expected 503 on repeat AUTH, got: "+r7);
					System.out.println("OK: PLAIN auth accepted, and repeated AUTH answered 503");

					send(d7Out,"MAIL FROM:<zaphod@myclient.com>");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("250"))
						throw new Exception("expected 250 MAIL FROM after AUTH, got: "+r7);
					send(d7Out,"RCPT TO:<tom@"+domain6+">");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("250"))
						throw new Exception("expected 250 RCPT TO after AUTH, got: "+r7);
					send(d7Out,"DATA");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("354"))
						throw new Exception("expected 354 DATA after AUTH, got: "+r7);
					send(d7Out,"Subject: "+subj7);
					send(d7Out,"");
					send(d7Out,"This message was delivered with AUTH PLAIN.");
					send(d7Out,".");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("250"))
						throw new Exception("expected 250 after DATA after AUTH, got: "+r7);
					send(d7Out,"QUIT");
					d7Out.flush();
				}
				for(int i=0;(i<20)&&(!new File(box6Path).exists());i++)
					Thread.sleep(100);
				checkBoxFile(box6Path,1,subj7,"This message was delivered with AUTH PLAIN.",false);
				System.out.println("OK: authenticated mail delivery stored intact");

				// 7c. LOGIN prompt rounds, and store rejections counting
				//     toward the 421 three strikes
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port6))
				{
					d7In=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					d7Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String r7=getReply(d7In);
					if(!r7.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+r7);
					send(d7Out,"EHLO myclient.com");
					d7Out.flush();
					do
					{
						r7=getReply(d7In);
					}
					while(r7.startsWith("250-"));
					send(d7Out,"STARTTLS");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("220"))
						throw new Exception("expected 220 ready to start TLS, got: "+r7);
					d7Sock=tlsWrap(sock);
					d7In=new BufferedReader(new InputStreamReader(d7Sock.getInputStream()));
					d7Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(d7Sock.getOutputStream())));
					send(d7Out,"EHLO myclient.com");
					d7Out.flush();
					do
					{
						r7=getReply(d7In);
					}
					while(r7.startsWith("250-"));
					send(d7Out,"AUTH LOGIN");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.equals("334 VXNlcm5hbWU6"))
						throw new Exception("expected 334 base64 Username prompt, got: "+r7);
					send(d7Out,b64Encode("zaphod"));
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.equals("334 UGFzc3dvcmQ6")) 
						throw new Exception("expected 334 base64 Password prompt, got: "+r7);
					for(int attempt=1;attempt<=3;attempt++)
					{
						send(d7Out,b64Encode("wrongpass"+attempt));
						d7Out.flush();
						r7=getReply(d7In);
						if(attempt<3)
						{
							if(!r7.startsWith("535 Not my credentials."))
								throw new Exception("expected 535 on bad LOGIN attempt "+attempt+", got: "+r7);
							send(d7Out,"AUTH LOGIN");
							d7Out.flush();
							r7=getReply(d7In);
							if(!r7.equals("334 VXNlcm5hbWU6")) 
								throw new Exception("expected 334 Username prompt again, got: "+r7);
							send(d7Out,b64Encode("zaphod"));
							d7Out.flush();
							r7=getReply(d7In);
							if(!r7.equals("334 UGFzc3dvcmQ6")) 
								throw new Exception("expected 334 Password prompt again, got: "+r7);
						}
					}
					if(!r7.startsWith("421 Quit Fishing"))
						throw new Exception("expected 421 after three bad logins, got: "+r7);
					System.out.println("OK: bad LOGIN rounds answered 535 with 421 on the third strike");

					// the session was dropped at the third strike; reconnect with
					// a fourth socket to check cancellation and syntax handling
					d7Sock.close();
					d7Sock=null;
				}
				try(Socket sock=new Socket(InetAddress.getLocalHost(),port6))
				{
					d7In=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					d7Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String r7=getReply(d7In);
					if(!r7.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+r7);
					send(d7Out,"EHLO myclient.com");
					d7Out.flush();
					do
					{
						r7=getReply(d7In);
					}
					while(r7.startsWith("250-"));
					send(d7Out,"STARTTLS");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("220"))
						throw new Exception("expected 220 ready to start TLS, got: "+r7);
					d7Sock=tlsWrap(sock);
					d7In=new BufferedReader(new InputStreamReader(d7Sock.getInputStream()));
					d7Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(d7Sock.getOutputStream())));
					send(d7Out,"EHLO myclient.com");
					d7Out.flush();
					do
					{
						r7=getReply(d7In);
					}
					while(r7.startsWith("250-"));
					send(d7Out,"AUTH LOGIN");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("334"))
						throw new Exception("expected 334 Username prompt, got: "+r7);
					send(d7Out,"*");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("501 Authentication cancelled"))
						throw new Exception("expected 501 cancelled on AUTH *, got: "+r7);
					send(d7Out,"AUTH");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("501 Syntax error"))
						throw new Exception("expected 501 on bare AUTH, got: "+r7);
					send(d7Out,"AUTH CRAM-MD5");
					d7Out.flush();
					r7=getReply(d7In);
					if(!r7.startsWith("504 Unrecognized authentication type"))
						throw new Exception("expected 504 on unknown AUTH mechanism, got: "+r7);
					System.out.println("OK: AUTH cancellation and syntax handled per RFC 4954");
					send(d7Out,"QUIT");
					d7Out.flush();
				}

				server6.shutdown();
				System.out.println("OK: auth-enabled mail server shut down politely");
			}
			finally
			{
				if(d7In!=null)
				{
					try{ d7In.close(); }catch(final Exception x){}
				}
				if(d7Out!=null) d7Out.close();
				if(d7Sock!=null)
				{
					try{ d7Sock.close(); }catch(final Exception x){}
				}
			}

			// 8. DSN: a seventh server whose store records the RFC 3461
			//    MAIL/RCPT parameters it receives at deliverDSN time
			final int port7;
			final ServerSocket probe7=new ServerSocket(0);
			port7=probe7.getLocalPort();
			probe7.close();
			final String ini7Path=buildIni(port7, false, false);
			final MailServerConfig config7=MailServer.initConfig(ini7Path);
			final String subj8="DSN delivered mail";
			final DSNStore dsnStore=new DSNStore(config7.getMailboxesPath(),config7.getDomain());
			BufferedReader d8In=null;
			PrintWriter d8Out=null;
			try
			{
				final MailServer server7=new MailServer("SMTP-TEST7",config7,dsnStore);
				server7.start();
				while((server7.isOK())&&(server7.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server7.isOK())
					throw new Exception("dsn test server did not start");
				final String domain7=config7.getDomain();
				System.out.println("OK: dsn-test mail server running on port "+port7);

				try(Socket sock=new Socket(InetAddress.getLocalHost(),port7))
				{
					d8In=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					d8Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String r8=getReply(d8In);
					if(!r8.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+r8);
					send(d8Out,"EHLO myclient.com");
					d8Out.flush();
					final StringBuilder ehlo8=new StringBuilder("");
					do
					{
						r8=getReply(d8In);
						ehlo8.append(r8).append('\n');
					}
					while(r8.startsWith("250-"));
					if(ehlo8.indexOf("DSN")<0)
						throw new Exception("expected DSN advertised in EHLO, got: "+ehlo8);
					System.out.println("OK: DSN advertised in EHLO");

					// 8a. bad DSN parameters are refused with 501, and
					//     non-DSN parameters stay refused with 502
					for(final String[] bad : new String[][]
					{
						{"MAIL FROM:<fred@myclient.com> RET=BULL","501 Syntax error in RET parameter"},
						{"MAIL FROM:<fred@myclient.com> RET=HDRS RET=FULL","501 Duplicate RET parameter"},
						{"MAIL FROM:<fred@myclient.com> RET=HDRS ENVID=","501 Syntax error in ENVID parameter"},
						{"MAIL FROM:<fred@myclient.com> ENVID=coffee-1 ENVID=coffee-2","501 Duplicate ENVID parameter"},
						{"MAIL FROM:<fred@myclient.com> RET=HDRS FROB=1","502 Parameters not supported"},
					})
					{
						send(d8Out,bad[0]);
						d8Out.flush();
						r8=getReply(d8In);
						if(!r8.startsWith(bad[1]))
							throw new Exception("expected "+bad[1]+" on \""+bad[0]+"\", got: "+r8);
					}
					System.out.println("OK: malformed MAIL DSN parameters answered 501, and unknown 502");

					send(d8Out,"MAIL FROM:<fred@myclient.com> RET=HDRS ENVID=coffee-1");
					d8Out.flush();
					r8=getReply(d8In);
					if(!r8.startsWith("250"))
						throw new Exception("expected 250 MAIL FROM with DSN params, got: "+r8);
					for(final String[] bad : new String[][]
					{
						{"RCPT TO:<tom@"+domain7+"> NOTIFY=NEVER,SUCCESS","501 Syntax error in NOTIFY parameter"},
						{"RCPT TO:<tom@"+domain7+"> NOTIFY=BOGUS","501 Syntax error in NOTIFY parameter"},
						{"RCPT TO:<tom@"+domain7+"> NOTIFY=","501 Syntax error in NOTIFY parameter"},
						{"RCPT TO:<tom@"+domain7+"> ORCPT=rfc822","501 Syntax error in ORCPT parameter"},
						{"RCPT TO:<tom@"+domain7+"> ORCPT=;tom@"+domain7,"501 Syntax error in ORCPT parameter"},
					})
					{
						send(d8Out,bad[0]);
						d8Out.flush();
						r8=getReply(d8In);
						if(!r8.startsWith(bad[1]))
							throw new Exception("expected "+bad[1]+" on \""+bad[0]+"\", got: "+r8);
					}
					System.out.println("OK: malformed RCPT DSN parameters answered 501");

					// 8b. good parameters flow through to the store
					send(d8Out,"RCPT TO:<tom@"+domain7+"> NOTIFY=SUCCESS,FAILURE ORCPT=rfc822;tom@"+domain7);
					d8Out.flush();
					r8=getReply(d8In);
					if(!r8.startsWith("250"))
						throw new Exception("expected 250 RCPT TO with DSN params, got: "+r8);
					send(d8Out,"DATA");
					d8Out.flush();
					r8=getReply(d8In);
					if(!r8.startsWith("354"))
						throw new Exception("expected 354 DATA, got: "+r8);
					send(d8Out,"Subject: "+subj8);
					send(d8Out,"");
					send(d8Out,"This message arrived with DSN requests.");
					send(d8Out,".");
					d8Out.flush();
					r8=getReply(d8In);
					if(!r8.startsWith("250"))
						throw new Exception("expected 250 after DATA, got: "+r8);

					// the transaction is committed, so the DSN
					// parameters are also noticed at delivery time
					if(("SUCCESS,FAILURE".equals(dsnStore.lastNotify))
					&&("rfc822;tom@"+domain7).equals(dsnStore.lastOrcpt)
					&&("HDRS".equals(dsnStore.lastRet))
					&&("coffee-1".equals(dsnStore.lastEnvid)))
						System.out.println("OK: DSN parameters delivered to the store verbatim");
					else
						throw new Exception("expected verbatim DSN params at deliverDSN, got: notify="+dsnStore.lastNotify+", orcpt="+dsnStore.lastOrcpt+", ret="+dsnStore.lastRet+", envid="+dsnStore.lastEnvid);

					// 8c. a follow-up transaction without DSN parameters
					//     starts DSN-clean, per resetDSN
					send(d8Out,"MAIL FROM:<fred@myclient.com>");
					d8Out.flush();
					r8=getReply(d8In);
					if(!r8.startsWith("250"))
						throw new Exception("expected 250 second MAIL FROM, got: "+r8);
					send(d8Out,"RCPT TO:<tom@"+domain7+">");
					d8Out.flush();
					r8=getReply(d8In);
					if(!r8.startsWith("250"))
						throw new Exception("expected 250 second RCPT TO, got: "+r8);
					send(d8Out,"DATA");
					d8Out.flush();
					r8=getReply(d8In);
					if(!r8.startsWith("354"))
						throw new Exception("expected 354 second DATA, got: "+r8);
					send(d8Out,"Subject: plain");
					send(d8Out,"");
					send(d8Out,"body");
					send(d8Out,".");
					d8Out.flush();
					r8=getReply(d8In);
					if(!r8.startsWith("250"))
						throw new Exception("expected 250 after second DATA, got: "+r8);
					if((dsnStore.lastNotify==null)
					&&(dsnStore.lastOrcpt==null)
					&&(dsnStore.lastRet==null)
					&&(dsnStore.lastEnvid==null)
					&&(dsnStore.lastHeader!=null))
						System.out.println("OK: follow-up transactions negotiated with no stale DSN parameters");
					else
						throw new Exception("expected stale DSN params to be cleared, got: notify="+dsnStore.lastNotify+", ret="+dsnStore.lastRet);
					send(d8Out,"QUIT");
					d8Out.flush();
				}
				server7.shutdown();
				System.out.println("OK: dsn-test mail server shut down politely");
			}
			finally
			{
				if(d8In!=null)
				{
					try{ d8In.close(); }catch(final Exception x){}
				}
				if(d8Out!=null) d8Out.close();
			}

			// 9. BDAT: an eighth plain server checks the RFC 3030
			//    CHUNKING flow: EHLO advertises it; a chunk with no
			//    MAIL/RCPT behind it is consumed and 503'd; bad
			//    parameters are 501'd without eating octets; a
			//    multi-chunk message is assembled verbatim; DATA,
			//    MAIL, and RCPT are refused until LAST; and the
			//    transaction is clean afterwards
			final int port8;
			final ServerSocket probe8=new ServerSocket(0);
			port8=probe8.getLocalPort();
			probe8.close();
			final String ini8Path=buildIni(port8, false, false);
			final MailServerConfig config8=MailServer.initConfig(ini8Path);
			final String box8Path=ini8Path.replace("mail.ini","mailboxes")+"/tom.mbox";
			final String subj9="chunked mail";
			BufferedReader d9In=null;
			PrintWriter d9Out=null;
			try
			{
				final MailServer server8=new MailServer("SMTP-TEST8",config8,new FileMailStore(config8.getMailboxesPath(),config8.getDomain()));
				server8.start();
				while((server8.isOK())&&(server8.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server8.isOK())
					throw new Exception("bdat test server did not start");
				final String domain8=config8.getDomain();
				System.out.println("OK: bdat-test mail server running on port "+port8);

				try(Socket sock=new Socket(InetAddress.getLocalHost(),port8))
				{
					d9In=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					d9Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String r9=getReply(d9In);
					if(!r9.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+r9);
					send(d9Out,"EHLO myclient.com");
					d9Out.flush();
					final StringBuilder ehlo9=new StringBuilder("");
					do
					{
						r9=getReply(d9In);
						ehlo9.append(r9).append('\n');
					}
					while(r9.startsWith("250-"));
					if(ehlo9.indexOf("CHUNKING")<0)
						throw new Exception("expected CHUNKING advertised in EHLO, got: "+ehlo9);
					System.out.println("OK: CHUNKING advertised in EHLO");

					// 9a. BDAT without MAIL: the announced octets are
					//     consumed and discarded, then 503
					send(d9Out,"BDAT 6 LAST");
					d9Out.flush();
					d9Out.write("abcdef");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("503"))
						throw new Exception("expected 503 BDAT without MAIL, got: "+r9);

					// 9b. bad parameters are 501'd, without eating the
					//     octets of the FOLLOWING valid command
					for(final String bad : new String[]
					{
						"BDAT",
						"BDAT -1",
						"BDAT 1.5 LAST",
						"BDAT 10 EXTRA",
					})
					{
						send(d9Out,bad);
						d9Out.flush();
						r9=getReply(d9In);
						if(!r9.startsWith("501"))
							throw new Exception("expected 501 on \""+bad+"\", got: "+r9);
					}
					System.out.println("OK: malformed BDAT parameters answered 501");

					// 9c. MAIL/RCPT are also outside the allowed set
					//     while chunks are in progress: two chunks go
					//     through, then MAIL and RCPT get 503, DATA
					//     gets 503, and the LAST chunk delivers only
					//     the received octets, verbatim
					final String chunk1="Subject: "+subj9+"\r\n\r\n";
					final String chunk2="chunko: ONE 2 THREE FOUR FIVE;";
					send(d9Out,"MAIL FROM:<fred@myclient.com>");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("250"))
						throw new Exception("expected 250 MAIL FROM, got: "+r9);
					send(d9Out,"RCPT TO:<tom@"+domain8+">");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("250"))
						throw new Exception("expected 250 RCPT TO, got: "+r9);
					send(d9Out,"BDAT "+chunk1.length());
					d9Out.flush();
					d9Out.write(chunk1);
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("250"))
						throw new Exception("expected 250 for chunk 1, got: "+r9);
					send(d9Out,"MAIL FROM:<evil@myclient.com>");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("503"))
						throw new Exception("expected 503 MAIL FROM between chunks, got: "+r9);
					send(d9Out,"RCPT TO:<evil@"+domain8+">");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("503"))
						throw new Exception("expected 503 RCPT TO between chunks, got: "+r9);
					send(d9Out,"DATA");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("503"))
						throw new Exception("expected 503 DATA between chunks, got: "+r9);
					System.out.println("OK: MAIL, RCPT, and DATA refused between BDAT chunks");
					send(d9Out,"BDAT "+chunk2.length()+" LAST");
					d9Out.flush();
					d9Out.write(chunk2);
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("250"))
						throw new Exception("expected 250 for final chunk, got: "+r9);
					checkBoxFile(box8Path,1,subj9,chunk2,false);
					System.out.println("OK: multi-chunk message delivered with octets verbatim");

					// 9d. the transaction is clean: a follow-up BDAT
					//     needs a fresh MAIL, and gets one
					send(d9Out,"BDAT 5 LAST");
					d9Out.flush();
					d9Out.write("hello");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("503"))
						throw new Exception("expected 503 BDAT without fresh MAIL, got: "+r9);
					send(d9Out,"MAIL FROM:<fred@myclient.com>");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("250"))
						throw new Exception("expected 250 MAIL FROM after LAST, got: "+r9);
					send(d9Out,"RCPT TO:<tom@"+domain8+">");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("250"))
						throw new Exception("expected 250 RCPT TO after LAST, got: "+r9);
					send(d9Out,"BDAT 5 LAST");
					d9Out.flush();
					d9Out.write("world");
					d9Out.flush();
					r9=getReply(d9In);
					if(!r9.startsWith("250"))
						throw new Exception("expected 250 for follow-up chunk, got: "+r9);
					System.out.println("OK: BDAT transaction reset after LAST");
					send(d9Out,"QUIT");
					d9Out.flush();
				}

				// 9e. DATA-transactions are isolated: two DATA
				//     deliveries in ONE session must each carry
				//     only their own body; the old behavior
				//     appended message 2's buffer to message 1's
				try(Socket sock2=new Socket(InetAddress.getLocalHost(),port8))
				{
					BufferedReader dAIn=new BufferedReader(new InputStreamReader(sock2.getInputStream()));
					PrintWriter dAOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock2.getOutputStream())));
					String rA=getReply(dAIn);
					if(!rA.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+rA);
					for(final String subjPart : new String[]{"d-one","d-two"})
					{
						send(dAOut,"MAIL FROM:<fred@myclient.com>");
						dAOut.flush();
						rA=getReply(dAIn);
						if(!rA.startsWith("250"))
							throw new Exception("expected 250 MAIL FROM for "+subjPart+", got: "+rA);
						send(dAOut,"RCPT TO:<tom@"+domain8+">");
						dAOut.flush();
						rA=getReply(dAIn);
						if(!rA.startsWith("250"))
							throw new Exception("expected 250 RCPT TO for "+subjPart+", got: "+rA);
						send(dAOut,"DATA");
						dAOut.flush();
						rA=getReply(dAIn);
						if(!rA.startsWith("354"))
							throw new Exception("expected 354 DATA for "+subjPart+", got: "+rA);
						send(dAOut,"Subject: "+subjPart);
						send(dAOut,"");
						send(dAOut,subjPart+" body");
						send(dAOut,".");
						dAOut.flush();
						rA=getReply(dAIn);
						if(!rA.startsWith("250"))
							throw new Exception("expected 250 after DATA for "+subjPart+", got: "+rA);
					}
					final String box8FileText=slurpFile(box8Path);
					if(countOccurrences(box8FileText,"d-one body")!=1)
						throw new Exception("expected d-one body once, got "+countOccurrences(box8FileText,"d-one body")+" (message concatenation?)");
					if(countOccurrences(box8FileText,"d-two body")!=1)
						throw new Exception("expected d-two body once, got "+countOccurrences(box8FileText,"d-two body")+" (message concatenation?)");
					System.out.println("OK: DATA transactions isolated within one session");
					send(dAOut,"QUIT");
					dAOut.flush();
				}
				server8.shutdown();
				System.out.println("OK: bdat-test mail server shut down politely");
			}
			finally
			{
				if(d9In!=null)
				{
					try{ d9In.close(); }catch(final Exception x){}
				}
				if(d9Out!=null) d9Out.close();
			}

			/*
			 * a ninth plain server checks RFC 6531: SMTPUTF8 is
			 * advertised alongside 8BITMIME, a non-ASCII address
			 * without the parameter is refused with the
			 * extension-specific code (550 for MAIL, 553 for
			 * RCPT), the extension lets a non-ASCII transaction
			 * through with its octets intact, it never leaks into
			 * the next transaction, a valued SMTPUTF8 parameter
			 * stays a 502, and the delivered header records
			 * UTF8SMTP as the WITH protocol
			 */
			final int port9;
			final ServerSocket probe9=new ServerSocket(0);
			port9=probe9.getLocalPort();
			probe9.close();
			final String ini9Path=buildIni(port9, false, false);
			final MailServerConfig config9=MailServer.initConfig(ini9Path);
			final String box9Path=ini9Path.replace("mail.ini","mailboxes")+"/tom.mbox";
			final String subj10="Gr\u00fc\u00dfe aus M\u00fcnchen";
			final String sender10="m\u00fcller@myclient.com";
			final String body10="na\u00efve caf\u00e9.";
			BufferedReader d10In=null;
			PrintWriter d10Out=null;
			try
			{
				final MailServer server9=new MailServer("SMTP-TEST9",config9,new FileMailStore(config9.getMailboxesPath(),config9.getDomain()));
				server9.start();
				while((server9.isOK())&&(server9.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server9.isOK())
					throw new Exception("smtputf8 test server did not start");
				final String domain9=config9.getDomain();
				System.out.println("OK: smtputf8-test mail server running on port "+port9);

				try(Socket sock=new Socket(InetAddress.getLocalHost(),port9))
				{
					d10In=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					d10Out=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(),"ISO-8859-1")));
					String r10=getReply(d10In);
					if(!r10.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+r10);
					send(d10Out,"EHLO myclient.com");
					d10Out.flush();
					final StringBuilder ehlo10=new StringBuilder("");
					do
					{
						r10=getReply(d10In);
						ehlo10.append(r10).append('\n');
					}
					while(r10.startsWith("250-"));
					if(ehlo10.indexOf("SMTPUTF8")<0)
						throw new Exception("expected SMTPUTF8 advertised in EHLO, got: "+ehlo10);
					if(ehlo10.indexOf("8BITMIME")<0)
						throw new Exception("expected 8BITMIME alongside SMTPUTF8, got: "+ehlo10);
					System.out.println("OK: SMTPUTF8 advertised in EHLO next to 8BITMIME");

					send(d10Out,"MAIL FROM:<"+sender10+">");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("550 5.6.7"))
						throw new Exception("expected 550 5.6.7 for a non-ASCII sender without SMTPUTF8, got: "+r10);
					send(d10Out,"MAIL FROM:<fred@myclient.com>");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("250"))
						throw new Exception("expected 250 for an ASCII sender, got: "+r10);
					send(d10Out,"RCPT TO:<"+sender10+">");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("553 5.6.7"))
						throw new Exception("expected 553 5.6.7 for a non-ASCII recipient without SMTPUTF8, got: "+r10);
					System.out.println("OK: non-ASCII addresses refused with 550 and 553 without SMTPUTF8");

					send(d10Out,"MAIL FROM:<"+sender10+"> SMTPUTF8");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("250"))
						throw new Exception("expected 250 for a non-ASCII sender with SMTPUTF8, got: "+r10);
					send(d10Out,"RCPT TO:<tom@"+domain9+">");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("250"))
						throw new Exception("expected 250 RCPT TO with SMTPUTF8, got: "+r10);
					send(d10Out,"DATA");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("354"))
						throw new Exception("expected 354 DATA with SMTPUTF8, got: "+r10);
					send(d10Out,"Subject: "+subj10);
					send(d10Out,"");
					send(d10Out,body10);
					send(d10Out,".");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("250"))
						throw new Exception("expected 250 after SMTPUTF8 DATA, got: "+r10);
					System.out.println("OK: SMTPUTF8 transaction accepted with a non-ASCII sender");

					send(d10Out,"MAIL FROM:<"+sender10+">");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("550 5.6.7"))
						throw new Exception("expected SMTPUTF8 to end with its transaction, got: "+r10);
					send(d10Out,"MAIL FROM:<fred@myclient.com>");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("250"))
						throw new Exception("expected 250 for the follow-up sender, got: "+r10);
					send(d10Out,"RCPT TO:<"+sender10+">");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("553 5.6.7"))
						throw new Exception("expected the follow-up transaction to be refused 553, got: "+r10);
					System.out.println("OK: SMTPUTF8 state is cleared with each transaction");

					send(d10Out,"MAIL FROM:<fred@myclient.com> SMTPUTF8=x");
					d10Out.flush();
					r10=getReply(d10In);
					if(!r10.startsWith("502"))
						throw new Exception("expected 502 for a valued SMTPUTF8 parameter, got: "+r10);
					System.out.println("OK: valued SMTPUTF8 parameter still answered 502");

					send(d10Out,"QUIT");
					d10Out.flush();
				}
				server9.shutdown();
				System.out.println("OK: smtputf8-test mail server shut down politely");
			}
			finally
			{
				if(d10In!=null)
				{
					try{ d10In.close(); }catch(final Exception x){}
				}
				if(d10Out!=null) d10Out.close();
			}

			final String box9Text=new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(box9Path)),"ISO-8859-1");
			if(box9Text.indexOf(" with UTF8SMTP;")<0)
				throw new Exception("expected WITH UTF8SMTP in the delivered Received header, got: "+box9Text);
			if(box9Text.indexOf("Subject: "+subj10)<0)
				throw new Exception("expected the non-ASCII subject stored intact, got: "+box9Text);
			if(box9Text.indexOf(body10)<0)
				throw new Exception("expected the non-ASCII body stored intact, got: "+box9Text);
			System.out.println("OK: UTF8SMTP recorded in the Received header, subject and body octets intact");

			/*
			 * a tenth server, with the test keystore, checks RFC 8689:
			 * REQUIRETLS is absent from a plain EHLO and present only
			 * once the session is TLS-protected, the parameter is
			 * refused 550 5.7.30 on a plain session, a valued
			 * parameter stays 502 and a repeated one 501, and a
			 * tagged message delivers over TLS
			 */
			final int port10;
			final ServerSocket probe10=new ServerSocket(0);
			port10=probe10.getLocalPort();
			probe10.close();
			final String ini10Path=buildTLSIni(port10);
			final MailServerConfig config10=MailServer.initConfig(ini10Path);
			final String box10Path=ini10Path.replace("mail.ini","mailboxes")+"/tom.mbox";
			final String subj11="requiretls mail";
			final String body11="This one is tagged for TLS on every hop.";
			BufferedReader reqIn=null;
			PrintWriter reqOut=null;
			SSLSocket reqSock=null;
			try
			{
				final MailServer server10=new MailServer("SMTP-TEST10",config10,new FileMailStore(config10.getMailboxesPath(),config10.getDomain()));
				server10.start();
				while((server10.isOK())&&(server10.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server10.isOK())
					throw new Exception("requiretls test server did not start");
				final String domain10=config10.getDomain();
				System.out.println("OK: requiretls-test mail server running on port "+port10);

				try(Socket sock=new Socket(InetAddress.getLocalHost(),port10))
				{
					reqIn=new BufferedReader(new InputStreamReader(sock.getInputStream()));
					reqOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream())));
					String q10=getReply(reqIn);
					if(!q10.startsWith("220"))
						throw new Exception("expected 220 greeting, got: "+q10);
					send(reqOut,"EHLO myclient.com");
					reqOut.flush();
					final StringBuilder ehloReq=new StringBuilder("");
					do
					{
						q10=getReply(reqIn);
						ehloReq.append(q10).append('\n');
					}
					while(q10.startsWith("250-"));
					if(ehloReq.indexOf("REQUIRETLS")>=0)
						throw new Exception("did not expect REQUIRETLS on a plain session, got: "+ehloReq);
					send(reqOut,"MAIL FROM:<fred@myclient.com> REQUIRETLS");
					reqOut.flush();
					q10=getReply(reqIn);
					if(!q10.startsWith("550 5.7.30"))
						throw new Exception("expected 550 5.7.30 for REQUIRETLS without TLS, got: "+q10);
					System.out.println("OK: REQUIRETLS refused with 550 5.7.30 on a plain session");

					send(reqOut,"STARTTLS");
					reqOut.flush();
					q10=getReply(reqIn);
					if(!q10.startsWith("220"))
						throw new Exception("expected 220 ready to start TLS, got: "+q10);
					reqSock=tlsWrap(sock);
					reqIn=new BufferedReader(new InputStreamReader(reqSock.getInputStream()));
					reqOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(reqSock.getOutputStream())));
					send(reqOut,"EHLO myclient.com");
					reqOut.flush();
					final StringBuilder ehloReq2=new StringBuilder("");
					do
					{
						q10=getReply(reqIn);
						ehloReq2.append(q10).append('\n');
					}
					while(q10.startsWith("250-"));
					if(ehloReq2.indexOf("REQUIRETLS")<0)
						throw new Exception("expected REQUIRETLS advertised over TLS, got: "+ehloReq2);
					System.out.println("OK: REQUIRETLS advertised in EHLO once TLS is active");

					send(reqOut,"MAIL FROM:<fred@myclient.com> REQUIRETLS=1");
					reqOut.flush();
					q10=getReply(reqIn);
					if(!q10.startsWith("502"))
						throw new Exception("expected 502 for a valued REQUIRETLS parameter, got: "+q10);
					send(reqOut,"MAIL FROM:<fred@myclient.com> REQUIRETLS REQUIRETLS");
					reqOut.flush();
					q10=getReply(reqIn);
					if(!q10.startsWith("501"))
						throw new Exception("expected 501 for a repeated REQUIRETLS parameter, got: "+q10);
					System.out.println("OK: valued and repeated REQUIRETLS parameters refused");

					send(reqOut,"MAIL FROM:<fred@myclient.com> REQUIRETLS");
					reqOut.flush();
					q10=getReply(reqIn);
					if(!q10.startsWith("250"))
						throw new Exception("expected 250 MAIL FROM with REQUIRETLS over TLS, got: "+q10);
					send(reqOut,"RCPT TO:<tom@"+domain10+">");
					reqOut.flush();
					q10=getReply(reqIn);
					if(!q10.startsWith("250"))
						throw new Exception("expected 250 RCPT TO for a REQUIRETLS message, got: "+q10);
					send(reqOut,"DATA");
					reqOut.flush();
					q10=getReply(reqIn);
					if(!q10.startsWith("354"))
						throw new Exception("expected 354 DATA for a REQUIRETLS message, got: "+q10);
					send(reqOut,"Subject: "+subj11);
					send(reqOut,"");
					send(reqOut,body11);
					send(reqOut,".");
					reqOut.flush();
					q10=getReply(reqIn);
					if(!q10.startsWith("250"))
						throw new Exception("expected 250 after REQUIRETLS DATA, got: "+q10);
					send(reqOut,"QUIT");
					reqOut.flush();
				}
				for(int i=0;(i<20)&&(!new File(box10Path).exists());i++)
					Thread.sleep(100);
				checkBoxFile(box10Path,1,subj11,body11,false);
				System.out.println("OK: REQUIRETLS-tagged message delivered over TLS");

				server10.shutdown();
				System.out.println("OK: requiretls-test mail server shut down politely");
			}
			finally
			{
				if(reqIn!=null)
				{
					try{ reqIn.close(); }catch(final Exception x){}
				}
				if(reqOut!=null) reqOut.close();
				if(reqSock!=null)
				{
					try{ reqSock.close(); }catch(final Exception x){}
				}
			}

			// 12. certificate selection and renewal: names are read from
			// the certificate, and a keystore replaced on disk is picked up
			// by the next handshake without a restart
			final int port11;
			final ServerSocket probe11=new ServerSocket(0);
			port11=probe11.getLocalPort();
			probe11.close();
			final String ini11Path=buildRenewIni(port11);
			final MailServerConfig config11=MailServer.initConfig(ini11Path);
			final String keystore11Path=config11.getSSLKeystorePath();
			final KeyStore keys11=KeyStore.getInstance(config11.getSSLKeystoreType());
			FileInputStream keysIn11=null;
			try
			{
				keysIn11=new FileInputStream(keystore11Path);
				keys11.load(keysIn11,config11.getSSLKeystorePassword().toCharArray());
			}
			finally
			{
				if(keysIn11!=null) keysIn11.close();
			}
			final KeyManagerFactory kmf11=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
			kmf11.init(keys11,config11.getSSLKeystorePassword().toCharArray());
			final SNIKeyManager sni11=new SNIKeyManager((X509ExtendedKeyManager)kmf11.getKeyManagers()[0],keys11,"coffeeftp");
			if((!SNIKeyManager.matches("*.example.com","mail.example.com"))
			||(SNIKeyManager.matches("*.example.com","example.com"))
			||(SNIKeyManager.matches("*.example.com","a.b.example.com"))
			||(!SNIKeyManager.matches("Mail.Example.COM.","mail.example.com")))
				throw new Exception("wildcard certificate names do not match per RFC 6125");
			if(!sni11.getCoveredNames().contains("localhost"))
				throw new Exception("certificate subject name not read: "+sni11.getCoveredNames());
			if(!"coffeeftp".equals(sni11.aliasFor("LOCALHOST")))
				throw new Exception("certificate alias not resolved from the requested name");
			if(sni11.aliasFor("mail.example.com")!=null)
				throw new Exception("a name no certificate covers resolved to an alias");
			if(!"coffeeftp".equals(sni11.chooseServerAlias("RSA",null,null)))
				throw new Exception("no default certificate offered when the client asks for no name");
			System.out.println("OK: certificate names resolved to aliases, wildcards bounded to one label");

			final MailServer server11=new MailServer("SMTP-TEST11",config11,new FileMailStore(config11.getMailboxesPath(),config11.getDomain()));
			Socket plain11=null;
			SSLSocket renewSock=null;
			try
			{
				server11.start();
				while((server11.isOK())&&(server11.getSMTPPort()<0))
					Thread.sleep(100);
				if(!server11.isOK())
					throw new Exception("renewal test server did not start");
				final SSLContext firstContext=server11.getSSLContext();
				if((firstContext==null)||(server11.getSSLContext()!=firstContext))
					throw new Exception("TLS context is not stable while the keystore is untouched");
				System.out.println("OK: renew-test mail server running on port "+port11+" with a stable TLS context");

				plain11=new Socket(InetAddress.getLocalHost(),port11);
				final BufferedReader renewIn=new BufferedReader(new InputStreamReader(plain11.getInputStream()));
				final PrintWriter renewOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(plain11.getOutputStream())));
				if(!getReply(renewIn).startsWith("220"))
					throw new Exception("expected 220 greeting on the renewal server");
				send(renewOut,"EHLO myclient.com");
				renewOut.flush();
				final StringBuilder renewEhlo=new StringBuilder("");
				do
				{
					final String line=getReply(renewIn);
					renewEhlo.append(line).append('\n');
				}
				while(renewEhlo.indexOf("250 ")<0);
				if(renewEhlo.indexOf("STARTTLS")<0)
					throw new Exception("STARTTLS not advertised before the renewal");
				send(renewOut,"STARTTLS");
				renewOut.flush();
				if(!getReply(renewIn).startsWith("220"))
					throw new Exception("STARTTLS refused before the renewal");
				renewSock=tlsWrap(plain11);
				System.out.println("OK: TLS handshake completed before the keystore replacement");
				renewSock.close();
				renewSock=null;
				plain11.close();
				plain11=null;

				final File keystore11File=new File(keystore11Path);
				if(!keystore11File.setLastModified(System.currentTimeMillis()+2000L))
					throw new Exception("unable to change the keystore timestamp");
				final SSLContext secondContext=server11.getSSLContext();
				if((secondContext==null)||(secondContext==firstContext))
					throw new Exception("a replaced keystore was not picked up");
				if(server11.getSSLContext()!=secondContext)
					throw new Exception("the server is still serving the old TLS context");
				System.out.println("OK: replaced keystore reloaded without a restart");

				plain11=new Socket(InetAddress.getLocalHost(),port11);
				final BufferedReader afterIn=new BufferedReader(new InputStreamReader(plain11.getInputStream()));
				final PrintWriter afterOut=new PrintWriter(new BufferedWriter(new OutputStreamWriter(plain11.getOutputStream())));
				if(!getReply(afterIn).startsWith("220"))
					throw new Exception("expected 220 greeting after the renewal");
				send(afterOut,"EHLO myclient.com");
				afterOut.flush();
				final StringBuilder afterEhlo=new StringBuilder("");
				do
				{
					final String line=getReply(afterIn);
					afterEhlo.append(line).append('\n');
				}
				while(afterEhlo.indexOf("250 ")<0);
				send(afterOut,"STARTTLS");
				afterOut.flush();
				if(!getReply(afterIn).startsWith("220"))
					throw new Exception("STARTTLS refused after the renewal");
				renewSock=tlsWrap(plain11);
				if(renewSock.getSession().getProtocol()==null)
					throw new Exception("no protocol after the renewal handshake");
				System.out.println("OK: TLS handshake completed on the reloaded certificate");

				server11.shutdown();
				System.out.println("OK: renew-test mail server shut down politely");
			}
			finally
			{
				if(renewSock!=null)
				{
					try{ renewSock.close(); }catch(final Exception x){}
				}
				if(plain11!=null)
				{
					try{ plain11.close(); }catch(final Exception x){}
				}
			}

			System.exit(0);
		}
		catch(final Throwable t)
		{
			System.err.println("FAILED: "+t);
			t.printStackTrace(System.err);
			if(in!=null)
			{
				try{ in.close(); }catch(final Exception x){}
			}
			if(out!=null) out.close();
			System.exit(1);
			return;
		}
	}

	/**
	 * reads a whole file as text
	 *
	 * @param filePath the file to read
	 * @return the file contents, with \n line separators
	 */
	private static String slurpFile(final String filePath)
		throws Exception
	{
		BufferedReader r=null;
		try
		{
			r=new BufferedReader(new InputStreamReader(new FileInputStream(filePath),"UTF-8"));
			final StringBuffer buf=new StringBuffer("");
			int c=r.read();
			while(c>=0)
			{
				buf.append((char)c);
				c=r.read();
			}
			return buf.toString();
		}
		finally
		{
			if(r!=null) r.close();
		}
	}

	/**
	 * counts occurrences of one string in another
	 *
	 * @param source the text to scan
	 * @param needle the substring to count
	 * @return the number of non-overlapping occurrences
	 */
	private static int countOccurrences(final String source, final String needle)
	{
		int num=0;
		int x=source.indexOf(needle);
		while(x>=0)
		{
			num++;
			x=source.indexOf(needle,x+needle.length());
		}
		return num;
	}

	/**
	 * brute-force check of the contents of one mailbox file,
	 * including subject, content-type, and message body text.
	 */
	private static void checkBoxFile(final String filePath, final int numExpectedMsgs, final String subj, final String body, final boolean isHtml)
		throws Exception
	{
		BufferedReader r=null;
		final StringBuffer whole=new StringBuffer("");
		try
		{
			r=new BufferedReader(new InputStreamReader(new FileInputStream(filePath),"UTF-8"));
			int numFound=0;
			boolean sawContentTypeOk=false;
			String line=null;
			while((line=r.readLine())!=null)
			{
				whole.append(line).append('\n');
				if(line.startsWith("From "))
					numFound++;
				if(isHtml)
				{
					if(line.equalsIgnoreCase("Content-Type: text/html"))
						sawContentTypeOk=true;
				}
				else
				{
					if(line.equalsIgnoreCase("Content-Type: text/plain"))
						sawContentTypeOk=true;
				}
			}
			final String expectContent=isHtml?"Content-Type: text/html":"Content-Type: text/plain";
			if(numFound!=numExpectedMsgs)
				throw new Exception("expected "+numExpectedMsgs+" messages in "+filePath+", got "+numFound);
			if(!sawContentTypeOk)
				throw new Exception("expected "+expectContent+" header in "+filePath);
			final String fileText=whole.toString();
			if(!fileText.contains("Subject: "+subj))
				throw new Exception("expected subject "+subj+" in "+filePath);
			// verify each body line made it into the file, with mbox
			// 'From ' escaping where applicable
			final String bodyNorm=body.replace("\r\n","\n").replace("\r","\n");
			final String[] bodyLines=bodyNorm.split("\n");
			for(final String bodyLine : bodyLines)
			{
				if(bodyLine.startsWith("From "))
				{
					if(!fileText.contains("\n>"+bodyLine+"\n"))
						throw new Exception("expected escaped body line '" + bodyLine + "' in "+filePath);
				}
				else
				{
					if(!fileText.contains("\n"+bodyLine+"\n"))
						throw new Exception("expected body line '"+bodyLine+"' in "+filePath);
				}
			}
		}
		finally
		{
			if(r!=null) r.close();
		}
	}

	/**
	 * write a mail.ini for the test, and a mailboxes tmp dir.
	 *
	 * @param port the TCP port for the SMTP test server
	 * @return the path of the created ini file
	 */
	private static String buildIni(final int port)
	{
		return buildIni(port, false);
	}

	private static String buildIni(final int port, final boolean withTLS)
	{
		return buildIni(port, withTLS, false);
	}

	/**
	 * write a mail.ini for the test, and a mailboxes tmp dir,
	 * with or without the test TLS keystore configured.
	 *
	 * @param port the TCP port for the SMTP test server
	 * @param withTLS true to configure the test keystore for STARTTLS
	 * @param sslRequired true to require STARTTLS before MAIL FROM
	 * @return the path of the created ini file
	 */
	private static String buildIni(final int port, final boolean withTLS, final boolean sslRequired)
	{
		final File dir=new File(System.getProperty("java.io.tmpdir"),"coffeesmtp"+System.currentTimeMillis()+"-"+port);
		dir.mkdirs();
		final String iniPath=new File(dir,"mail.ini").getAbsolutePath().replace('\\','/');
		PrintWriter w=null;
		try
		{
			w=new PrintWriter(new BufferedWriter(new OutputStreamWriter(new FileOutputStream(iniPath),"UTF-8")));
			w.println("DOMAIN=localhost");
			w.println("PORT="+port);
			w.println("MAILBOXES="+(new File(dir,"mailboxes").getAbsolutePath().replace('\\','/')));
			w.println("MAXMSGS=4");
			w.println("MAXMSGSIZE=5000");
			w.println("DEBUG=FALSE");
			w.println("LOGFILE=");
			if(withTLS)
			{
				w.println("SSLKEYSTOREPATH="+new File("tests/testkeystore.jks").getAbsolutePath().replace('\\','/'));
				w.println("SSLKEYSTOREPASSWORD=changeit");
			}
			if(sslRequired)
				w.println("SSLREQUIRED=TRUE");
		}
		catch(final Exception e)
		{
			System.err.println("FAILED writing test ini file: "+e.getMessage());
			System.exit(1);
			return null;
		}
		finally
		{
			if(w!=null) w.close();
		}
		return iniPath;
	}

	/**
	 * write a mail.ini for the test with the test TLS keystore
	 * configured
	 *
	 * @param port the TCP port for the SMTP test server
	 * @return the path of the created ini file
	 */
	private static String buildTLSIni(final int port)
	{
		return buildIni(port, true);
	}

	/**
	 * write a mail.ini whose keystore is a private copy of the test
	 * keystore, so the test can replace that copy while the server
	 * runs without disturbing the shared test fixture
	 *
	 * @param port the TCP port for the SMTP test server
	 * @return the path of the created ini file
	 */
	private static String buildRenewIni(final int port)
	{
		final File dir=new File(System.getProperty("java.io.tmpdir"),"coffeesmtp-renew"+System.currentTimeMillis()+"-"+port);
		dir.mkdirs();
		final File keystore=new File(dir,"renew.jks");
		final String iniPath=new File(dir,"mail.ini").getAbsolutePath().replace('\\','/');
		InputStream src=null;
		OutputStream dst=null;
		PrintWriter w=null;
		try
		{
			src=new FileInputStream(new File("tests/testkeystore.jks"));
			dst=new FileOutputStream(keystore);
			final byte[] buf=new byte[8192];
			int n=src.read(buf);
			while(n>0)
			{
				dst.write(buf,0,n);
				n=src.read(buf);
			}
			dst.close();
			dst=null;
			src.close();
			src=null;
			w=new PrintWriter(new BufferedWriter(new OutputStreamWriter(new FileOutputStream(iniPath),"UTF-8")));
			w.println("DOMAIN=localhost");
			w.println("PORT="+port);
			w.println("MAILBOXES="+(new File(dir,"mailboxes").getAbsolutePath().replace('\\','/')));
			w.println("MAXMSGS=4");
			w.println("MAXMSGSIZE=5000");
			w.println("DEBUG=FALSE");
			w.println("LOGFILE=");
			w.println("SSLKEYSTOREPATH="+keystore.getAbsolutePath().replace('\\','/'));
			w.println("SSLKEYSTOREPASSWORD=changeit");
		}
		catch(final Exception e)
		{
			System.err.println("FAILED writing the renewal test ini: "+e.getMessage());
			System.exit(1);
			return null;
		}
		finally
		{
			if(src!=null)
			{
				try{ src.close(); }catch(final Exception x){}
			}
			if(dst!=null)
			{
				try{ dst.close(); }catch(final Exception x){}
			}
			if(w!=null) w.close();
		}
		return iniPath;
	}

	/**
	 * Wraps a connected plain socket into a client-mode TLS
	 * socket that trusts any test certificate
	 *
	 * @param plainSock the connected plaintext socket
	 * @return the TLS-secured socket, handshaken
	 */
	private static SSLSocket tlsWrap(final Socket plainSock)
		throws Exception
	{
		final TrustManager[] tms=new TrustManager[]{new X509TrustManager()
		{
			public void checkClientTrusted(final X509Certificate[] c, final String t){}
			public void checkServerTrusted(final X509Certificate[] c, final String t){}
			public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
		}};
		final SSLContext ctx=SSLContext.getInstance("TLS");
		ctx.init(null,tms,new SecureRandom());
		final SSLSocket sock=(SSLSocket)ctx.getSocketFactory().createSocket(plainSock,InetAddress.getLocalHost().getHostAddress(),plainSock.getPort(),false);
		sock.setUseClientMode(true);
		sock.setSoTimeout(60000);
		sock.startHandshake();
		return sock;
	}

	/**
	 * A MailStore with a sender filter and sender-aware
	 * recipient filtering, exercising the new hooks, all of
	 * which decide their own SMTP response strings.
	 */
	private static class FilterStore implements MailStore
	{
		private int msgs=0;

		@Override
		public String checkSender(final String sender)
		{
			if((sender==null)||(sender.equalsIgnoreCase("evil@villains.com")))
				return "551 Unwelcome at this server.";
			if(sender.equalsIgnoreCase("bad@format.net"))
				return "garbage!"; // malformed: must fail safe to 551
			return null;
		}

		@Override
		public String checkRecipient(final String recipient, final String sender)
		{
			if((sender!=null)&&(sender.equalsIgnoreCase("pest@villains.com")))
				return "553 Not on the guest list.";
			return null;
		}

		@Override
		public int messageCount(final String recipient)
		{
			return msgs;
		}

		@Override
		public String deliver(final String from, final String to, final String rawMessage, final MailMessage message, final String receivedHeader)
		{
			if((rawMessage==null)||(rawMessage.length()==0))
				return "451 Empty raw message.";
			if((message.getSubject()!=null)&&(message.getSubject().startsWith("SPAM")))
				return "552 This store hates spam.";
			msgs++;
			return null;
		}

		@Override
		public String authorize(String user, String password)
		{
			return null;
		}
	}
}
