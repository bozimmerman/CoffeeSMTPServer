package com.planet_ink.coffee_smtp.util;

import java.io.FileInputStream;
import java.security.KeyStore;
import java.security.SecureRandom;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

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
 * Builds the global SSLContext for the SMTP server, from the
 * SSLKEYSTORE* settings in MailServerConfig, or returns null
 * when TLS is not configured.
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
	public static synchronized SSLContext build(final MailServerConfig config)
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

			final KeyManagerFactory kmf = KeyManagerFactory.getInstance(config.getSSLKeyManagerEncoding());
			kmf.init(keyStore, passphrase);

			final SSLContext context = SSLContext.getInstance(config.getSSLProtocol());
			context.init(kmf.getKeyManagers(), null, new SecureRandom());
			return context;
		}
		catch(final Exception e)
		{
			Log.errOut("SMTPSSLContext","SSL configuration failed: "+e.getMessage());
			return null;
		}
	}
}
