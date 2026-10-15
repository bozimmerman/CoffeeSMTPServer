package com.planet_ink.coffee_smtp.util;

import java.io.*;
import java.util.*;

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
 * A Properties extension containing the whole of the configuration
 * entries the SMTP server needs to operate...
 *
 * @author Bo Zimmerman
 */
public class MailServerConfig extends Properties
{
	private static final long serialVersionUID = 1L;

	/**
	 * Loads the entire config from the given ini file
	 *
	 * @param path the path and/or name of the ini file
	 * @throws IOException a file error, typically file-not-found
	 */
	public void initConfig(final String path) throws IOException
	{
		final Properties p=new Properties();
		final File F=new File(path);
		if((p==null)||(!F.exists()))
			throw new IOException("Unable to load ini file "+path);
		final FileInputStream fis=new FileInputStream(F);
		try
		{
			p.load(fis);
		}
		finally
		{
			fis.close();
		}
		final Enumeration<?> keys=p.propertyNames();
		while(keys.hasMoreElements())
		{
			final String key=(String)keys.nextElement();
			super.put(key.toUpperCase().trim(),p.getProperty(key));
		}
	}

	/**
	 * Fetches the value of the given config entry as a trimmed
	 * String, or an empty string if not found.
	 *
	 * @param key the ini file key, case-insensitive
	 * @return the value of the key as a trimmed String, or ""
	 */
	public String getStr(final String key)
	{
		if(key==null)
			return "";
		final String s=super.getProperty(key.toUpperCase().trim());
		if(s==null)
			return "";
		return s.trim();
	}

	/**
	 * Fetches the value of the given config entry as an int,
	 * or 0 if it is not set or not parsable.
	 *
	 * @param key the ini file key, case-insensitive
	 * @return the value as an int, or 0
	 */
	public int getInt(final String key)
	{
		final String s=getStr(key);
		if(s.length()==0)
			return 0;
		try
		{
			return Integer.parseInt(s);
		}
		catch(final Exception e)
		{
		}
		return 0;
	}

	/**
	 * Fetches the value of the given config entry as a long,
	 * or 0 if it is not set or not parsable.
	 *
	 * @param key the ini file key, case-insensitive
	 * @return the value as a long, or 0
	 */
	public long getLong(final String key)
	{
		final String s=getStr(key);
		if(s.length()==0)
			return 0;
		try
		{
			return Long.parseLong(s);
		}
		catch(final Exception e)
		{
		}
		return 0;
	}

	/**
	 * Fetches the value of the given config entry as a boolean,
	 * accepting for TRUE: true, yes, on, 1, or any number >=1.
	 * Returns false for anything else, or for unset values.
	 *
	 * @param key the ini file key, case-insensitive
	 * @return the value as a boolean
	 */
	public boolean getBool(final String key)
	{
		final String s=getStr(key).toUpperCase();
		return s.startsWith("T")||s.startsWith("1")||s.startsWith("Y")||s.startsWith("O");
	}

	/**
	 * The port number the server listens on (required!)
	 */
	public final int getPort()
	{
		return getInt("PORT");
	}
	/**
	 * The bind address, or "" for all addresses
	 */
	public final String getBind()
	{
		return getStr("BIND");
	}
	/**
	 * The connection listen backlog, 0 for the default (6)
	 */
	public final int getBacklog()
	{
		return getInt("BACKLOG");
	}
	/**
	 * The maximum number of simultaneously handled smtp requests, 0 for default (10)
	 */
	public final int getMaxThreads()
	{
		return getInt("MAXTHREADS");
	}
	/**
	 * The number of minutes to give each smtp request to complete (default 10)
	 */
	public final int getRequestTimeoutMins()
	{
		return getInt("REQUESTTIMEOUTMINS");
	}
	/**
	 * The maximum number of bytes per message, 0 for unlimited
	 */
	public final long getMaxMsgSize()
	{
		return getLong("MAXMSGSIZE");
	}
	/**
	 * The maximum number of messages per mail box, 0 for unlimited
	 */
	public final int getMaxMsgs()
	{
		return getInt("MAXMSGS");
	}
	/**
	 * The domain this mail server delivers mail for (required)
	 */
	public final String getDomain()
	{
		return getStr("DOMAIN").toLowerCase();
	}
	/**
	 * The directory where the default MailStore stores mailbox files
	 */
	public final String getMailboxesPath()
	{
		return getStr("MAILBOXES");
	}
	/**
	 * Whether verbose protocol debugging is turned on
	 */
	public final boolean isDebugging()
	{
		return getBool("DEBUG");
	}
	/**
	 * The optional name of a log file to write log entries to, or "" for console only
	 */
	public final String getLogFilename()
	{
		return getStr("LOGFILE");
	}
	/**
	 * Whether outbound sending by the smtp client is disabled
	 */
	public final boolean isDisabled()
	{
		return getBool("DISABLED");
	}
	/**
	 * The path to the SSL keystore, or "" for no TLS support at all
	 */
	public final String getSSLKeystorePath()
	{
		return getStr("SSLKEYSTOREPATH");
	}
	/**
	 * The password to the SSL keystore, or ""
	 */
	public final String getSSLKeystorePassword()
	{
		return getStr("SSLKEYSTOREPASSWORD");
	}
	/**
	 * The SSL keystore type, or "" for the "jks" default
	 */
	public final String getSSLKeystoreType()
	{
		final String s=getStr("SSLKEYSTORETYPE");
		return (s.length()>0)?s:"jks";
	}
	/**
	 * The SSL key manager encoding, or "" for the "SunX509" default
	 */
	public final String getSSLKeyManagerEncoding()
	{
		final String s=getStr("SSLKEYMANAGERENCODING");
		return (s.length()>0)?s:"SunX509";
	}
	/**
	 * The SSL protocol family for the TLS handshake, or "" for the "TLS" default
	 */
	public final String getSSLProtocol()
	{
		final String s=getStr("SSLPROTOCOL");
		return (s.length()>0)?s:"TLS";
	}
	/**
	 * Whether MAIL FROM is refused on sessions that have not upgraded to TLS via STARTTLS
	 */
	public final boolean isSSLRequired()
	{
		return getBool("SSLREQUIRED");
	}
}
