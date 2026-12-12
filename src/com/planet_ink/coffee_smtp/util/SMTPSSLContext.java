package com.planet_ink.coffee_smtp.util;

import java.io.File;
import java.io.FileInputStream;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.util.Enumeration;
import java.util.Vector;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.X509ExtendedKeyManager;

import com.planet_ink.coffee_common.logging.Log;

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
 * Builds an SSLContext for the SMTP server from the SSLKEYSTORE* settings in
 * MailServerConfig, or returns null when TLS is not configured.
 *
 * @author Bo Zimmerman
 */
public class SMTPSSLContext
{
	/**
	 * Build an SSLContext from the server's keystore configuration.  
	 *
	 * @param config the server configuration
	 * @return a ready SSLContext, or null if TLS is not configured or fails
	 */
	public static SSLContext build(final MailServerConfig config)
	{
		return buildContext(config, true);
	}

	/**
	 * The last-modified time of the configured keystore file.
	 *
	 * @param config the server configuration
	 * @return the keystore timestamp, or zero
	 */
	public static long keystoreStamp(final MailServerConfig config)
	{
		final String path = (config == null) ? null : config.getSSLKeystorePath();
		if((path == null) || (path.length() == 0))
			return 0L;
		final File file = new File(path);
		return file.exists() ? file.lastModified() : 0L;
	}

	/**
	 * Build a context, optionally reporting what it found in the keystore.
	 *
	 * @param config the server configuration
	 * @param announce whether to log the keystore contents
	 * @return the context, or null when it cannot be built
	 */
	private static SSLContext buildContext(final MailServerConfig config, final boolean announce)
	{
		try
		{
			if((config.getSSLKeystorePath()==null)
			||(config.getSSLKeystorePath().length()==0)
			||(config.getSSLKeystorePassword()==null)
			||(config.getSSLKeystoreType()==null)
			||(config.getSSLKeyManagerEncoding()==null))
			{
				Log.debugOut("SMTPSSLContext","SSL not configured.");
				return null;
			}
			final char[] passphrase = config.getSSLKeystorePassword().toCharArray();
			final KeyStore keyStore = KeyStore.getInstance(config.getSSLKeystoreType());
			final FileInputStream keystoreIn = new FileInputStream(config.getSSLKeystorePath());
			try
			{
				keyStore.load(keystoreIn, passphrase);
			}
			finally
			{
				keystoreIn.close();
			}

			final String defaultAlias = chooseDefaultAlias(keyStore, config);
			final KeyManagerFactory kmf = KeyManagerFactory.getInstance(config.getSSLKeyManagerEncoding());
			kmf.init(keyStore, passphrase);
			final KeyManager[] managers = wrapKeyManagers(kmf.getKeyManagers(), keyStore, defaultAlias);
			if(announce)
				announceKeystore(keyStore, config, defaultAlias);

			final SSLContext context = SSLContext.getInstance(config.getSSLProtocol());
			context.init(managers, null, new SecureRandom());
			return context;
		}
		catch(final Exception e)
		{
			Log.errOut("SMTPSSLContext","SSL configuration failed: "+e.getMessage());
			return null;
		}
	}

	/**
	 * Wrap the JVM's key manager so certificate selection honours the host
	 * name the client asked for.
	 *
	 * @param managers the managers built from the keystore
	 * @param keyStore the keystore they came from
	 * @param defaultAlias the alias to answer with when SNI decides nothing
	 * @return the managers to install in the context
	 */
	private static KeyManager[] wrapKeyManagers(final KeyManager[] managers, final KeyStore keyStore, final String defaultAlias)
	{
		for(int i=0;i<managers.length;i++)
		{
			if(managers[i] instanceof X509ExtendedKeyManager)
				managers[i] = new SNIKeyManager((X509ExtendedKeyManager)managers[i], keyStore, defaultAlias);
		}
		return managers;
	}

	/**
	 * Pick the alias answered with when a client asks for no name.
	 *
	 * @param keyStore the keystore
	 * @param config the server configuration
	 * @return the default alias, or null when the keystore has no key entries
	 */
	private static String chooseDefaultAlias(final KeyStore keyStore, final MailServerConfig config)
	{
		try
		{
			String first = null;
			final Enumeration<String> entries = keyStore.aliases();
			while(entries.hasMoreElements())
			{
				final String alias = entries.nextElement();
				if(!keyStore.isKeyEntry(alias))
					continue;
				if(first == null)
					first = alias;
				final Certificate[] chain = keyStore.getCertificateChain(alias);
				if((chain == null) || (chain.length == 0) || (!(chain[0] instanceof X509Certificate)))
					continue;
				final Vector<String> covered = SNIKeyManager.certificateNames((X509Certificate)chain[0]);
				for(int i=0;i<covered.size();i++)
				{
					if(SNIKeyManager.matches(covered.get(i), config.getDomain()))
						return alias;
				}
			}
			return first;
		}
		catch(final Exception e)
		{
			Log.errOut("SMTPSSLContext","Unable to choose a default certificate: "+e.getMessage());
			return null;
		}
	}

	/**
	 * Report what the keystore will show senders, and warn about the two
	 * mistakes that make senders fail on their side: a certificate that is not
	 * currently valid, and a chain that stops at the leaf.
	 *
	 * @param keyStore the keystore
	 * @param config the server configuration
	 * @param defaultAlias the alias used when no name is requested
	 */
	private static void announceKeystore(final KeyStore keyStore, final MailServerConfig config, final String defaultAlias)
	{
		try
		{
			final Enumeration<String> entries = keyStore.aliases();
			while(entries.hasMoreElements())
			{
				final String alias = entries.nextElement();
				if(!keyStore.isKeyEntry(alias))
					continue;
				final Certificate[] chain = keyStore.getCertificateChain(alias);
				if((chain == null) || (chain.length == 0) || (!(chain[0] instanceof X509Certificate)))
				{
					Log.errOut("SMTPSSLContext","Certificate entry '"+alias+"' has no certificate chain and cannot be used.");
					continue;
				}
				final X509Certificate leaf = (X509Certificate)chain[0];
				final Vector<String> covered = SNIKeyManager.certificateNames(leaf);
				Log.sysOut("SMTPSSLContext","Certificate '"+alias+"' covers "+covered
						+((alias.equals(defaultAlias))?" (default)":"")+".");
				try
				{
					leaf.checkValidity();
				}
				catch(final CertificateExpiredException e)
				{
					Log.errOut("SMTPSSLContext","Certificate '"+alias+"' expired on "+leaf.getNotAfter()+"; senders will refuse or downgrade.");
				}
				catch(final CertificateNotYetValidException e)
				{
					Log.errOut("SMTPSSLContext","Certificate '"+alias+"' is not valid until "+leaf.getNotBefore()+"; senders will refuse or downgrade.");
				}
				if(chain.length == 1)
				{
					if(leaf.getSubjectX500Principal().equals(leaf.getIssuerX500Principal()))
						Log.errOut("SMTPSSLContext","Certificate '"+alias+"' is self-signed; only senders that pin it will trust this server.");
					else
						Log.errOut("SMTPSSLContext","Certificate '"+alias+"' has no intermediate certificates in the keystore;"
								+" senders that need a complete chain will fail, so import the full chain into this entry.");
				}
			}
		}
		catch(final Exception e)
		{
			Log.errOut("SMTPSSLContext","Unable to inspect the keystore: "+e.getMessage());
		}
	}
}
