package com.planet_ink.coffee_smtp.util;

import java.net.Socket;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Collection;
import java.util.Enumeration;
import java.util.Hashtable;
import java.util.Iterator;
import java.util.List;
import java.util.Vector;

import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.StandardConstants;
import javax.net.ssl.X509ExtendedKeyManager;

import com.planet_ink.coffee_common.logging.Log;

/*
   Copyright 2026-2026 Bo Zimmerman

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
 * Picks the certificate a TLS client is shown, using the
 * host name the client asked for. 
 *
 * @author Bo Zimmerman
 */
public class SNIKeyManager extends X509ExtendedKeyManager
{
	private final X509ExtendedKeyManager	delegate;
	private final Hashtable<String,String>	names;
	private final Vector<String>			aliases;
	private final String					defaultAlias;

	/**
	 * Wrap a key manager with SNI based alias selection.
	 *
	 * @param delegate the key manager the JVM built from the keystore
	 * @param keyStore the keystore the delegate was built from
	 * @param defaultAlias the alias answered with when SNI decides nothing, or null
	 */
	public SNIKeyManager(final X509ExtendedKeyManager delegate, final KeyStore keyStore, final String defaultAlias)
	{
		this.delegate = delegate;
		this.names = new Hashtable<String,String>();
		this.aliases = new Vector<String>();
		this.defaultAlias = defaultAlias;
		try
		{
			final Enumeration<String> entries=keyStore.aliases();
			while(entries.hasMoreElements())
			{
				final String alias=entries.nextElement();
				if(!keyStore.isKeyEntry(alias))
					continue;
				aliases.addElement(alias);
				final Certificate[] chain=keyStore.getCertificateChain(alias);
				if((chain==null)
				||(chain.length==0)
				||(!(chain[0] instanceof X509Certificate)))
					continue;
				final X509Certificate cert=(X509Certificate)chain[0];
				final Vector<String> covered=certificateNames(cert);
				for(int i=0;i<covered.size();i++)
				{
					final String name=covered.get(i).toLowerCase();
					if(!names.containsKey(name))
						names.put(name,alias);
				}
			}
		}
		catch(final Exception e)
		{
			Log.errOut("SNIKeyManager","Unable to map certificate names: "+e.getMessage());
		}
	}

	/**
	 * The names the certificates in this keystore cover, for
	 * logging and tests.
	 *
	 * @return the covered names, lower cased
	 */
	public Vector<String> getCoveredNames()
	{
		return new Vector<String>(names.keySet());
	}

	/**
	 * Whether a certificate name covers a host name.
	 *
	 * @param certName the name from the certificate
	 * @param hostName the name the client asked for
	 * @return true when the certificate name covers the host
	 */
	public static boolean matches(final String certName, final String hostName)
	{
		if((certName==null)||(hostName==null))
			return false;
		
		final String cert=((certName.endsWith("."))?certName.substring(0,certName.length()-1):certName).toLowerCase();
		final String host=((hostName.endsWith("."))?hostName.substring(0,hostName.length()-1):hostName).toLowerCase();
		if(cert.startsWith("*."))
		{
			final String suffix=cert.substring(1);
			if(!host.endsWith(suffix))
				return false;
			final String label=host.substring(0,host.length()-suffix.length());
			return (label.length()>0)&&(label.indexOf('.')<0);
		}
		return cert.equals(host);
	}

	/**
	 * Resolve an SNI host name to the alias whose
	 * certificate covers it.
	 *
	 * @param hostName the requested host name
	 * @return the alias, or null when no certificate covers that name
	 */
	public String aliasFor(final String hostName)
	{
		if(hostName==null)
			return null;
		final String exact=names.get(((hostName.endsWith("."))?hostName.substring(0,hostName.length()-1):hostName).toLowerCase());
		if(exact!=null)
			return exact;
		final Enumeration<String> covered=names.keys();
		while(covered.hasMoreElements())
		{
			final String name=covered.nextElement();
			if(matches(name,hostName))
				return names.get(name);
		}
		return null;
	}

	@Override
	public String chooseServerAlias(final String keyType, final Principal[] issuers, final Socket socket)
	{
		String sniName = null;
		try { sniName = sniName(((SSLSocket)socket).getHandshakeSession()); } catch(Exception e) {}
		final String alias=aliasFor(sniName);
		if(usable(alias,keyType,issuers))
			return alias;
		if(usable(defaultAlias,keyType,issuers))
			return defaultAlias;
		for(int i=0;i<aliases.size();i++)
		{
			if(usable(aliases.get(i),keyType,issuers))
				return aliases.get(i);
		}
		return delegate.chooseServerAlias(keyType,issuers,socket);
	}

	@Override
	public String chooseEngineServerAlias(final String keyType, final Principal[] issuers, final SSLEngine engine)
	{
		String sniName=null;
		try { sniName =  sniName(engine.getHandshakeSession()); } catch(Exception e) {}
		final String alias=aliasFor(sniName);
		if(usable(alias,keyType,issuers))
			return alias;
		if(usable(defaultAlias,keyType,issuers))
			return defaultAlias;
		for(int i=0;i<aliases.size();i++)
		{
			if(usable(aliases.get(i),keyType,issuers))
				return aliases.get(i);
		}
		return delegate.chooseEngineServerAlias(keyType,issuers,engine);
	}

	/**
	 * Whether an alias holds a private key of the
	 * requested type, and a chain that satisfies the
	 * requested issuers.
	 *
	 * @param alias the alias to test, possibly null
	 * @param keyType the key algorithm the handshake asked for
	 * @param issuers the acceptable issuers, or null
	 * @return true when this alias can answer the handshake
	 */
	private boolean usable(final String alias, final String keyType, final Principal[] issuers)
	{
		if(alias==null)
			return false;
		final PrivateKey key=delegate.getPrivateKey(alias);
		if(key==null)
			return false;
		if(!keyTypeMatches(keyType,key.getAlgorithm()))
			return false;
		if(issuers==null)
			return true;
		final X509Certificate[] chain=delegate.getCertificateChain(alias);
		if(chain==null)
			return false;
		for(int c=0;c<chain.length;c++)
		{
			for(int i=0;i<issuers.length;i++)
			{
				if(chain[c].getIssuerX500Principal().getName().equalsIgnoreCase(issuers[i].getName()))
					return true;
			}
		}
		return false;
	}

	/**
	 * Whether a private key algorithm can answer a
	 * handshake that asked for a given key type,
	 * allowing for the JSSE's abbreviations.
	 *
	 * @param requested the key type the handshake asked for
	 * @param algorithm the algorithm the private key reports
	 * @return true when the key can be used
	 */
	private static boolean keyTypeMatches(final String requested, final String algorithm)
	{
		if((requested==null)
		||(requested.equalsIgnoreCase(algorithm))
		||(requested.equals("EC")&&(algorithm.equalsIgnoreCase("ECDSA")||algorithm.equalsIgnoreCase("EC")))
		||(requested.equals("ECDSA")&&algorithm.equalsIgnoreCase("EC"))
		||((requested.equals("RSA")||requested.equals("RSASSA-PSS"))
			&&(algorithm.equalsIgnoreCase("RSA")||algorithm.equalsIgnoreCase("RSASSA-PSS"))))
			return true;
		return false;
	}

	/**
	 * Read the Server Name Indication value out of a
	 * handshake session.
	 *
	 * @param session the session, possibly null or not extended
	 * @return the requested host name, or null
	 */
	private static String sniName(final SSLSession session)
	{
		if(!(session instanceof ExtendedSSLSession))
			return null;
		final List<SNIServerName> requested=((ExtendedSSLSession)session).getRequestedServerNames();
		if(requested==null)
			return null;
		for(int i=0;i<requested.size();i++)
		{
			final SNIServerName name=requested.get(i);
			if((name.getType()==StandardConstants.SNI_HOST_NAME)
			&&(name instanceof SNIHostName))
				return ((SNIHostName)name).getAsciiName();
		}
		return null;
	}

	/**
	 * The names one certificate covers: every DNS subject
	 * alternative name, or the subject common name when
	 * the certificate has none.
	 *
	 * @param cert the certificate
	 * @return the covered names
	 */
	public static Vector<String> certificateNames(final X509Certificate cert)
	{
		final Vector<String> covered=new Vector<String>();
		try
		{
			final Collection<List<?>> alternatives=cert.getSubjectAlternativeNames();
			if(alternatives!=null)
			{
				for(final Iterator<List<?>> it=alternatives.iterator();it.hasNext();)
				{
					final List<?> entry=it.next();
					if((entry.size()>=2)
					&&(entry.get(0) instanceof Integer)
					&&(((Integer)entry.get(0)).intValue()==2)
					&&(entry.get(1) instanceof String))
						covered.addElement((String)entry.get(1));
				}
			}
			if(covered.size()==0)
			{
				for(final Rdn rdn : new LdapName(cert.getSubjectX500Principal().getName()).getRdns())
				{
					if(rdn.getType().equalsIgnoreCase("CN"))
						covered.addElement(String.valueOf(rdn.getValue()));
				}
			}
		}
		catch(final Exception e)
		{
			Log.errOut("SNIKeyManager","Unable to read certificate names: "+e.getMessage());
		}
		return covered;
	}

	@Override
	public String[] getClientAliases(final String keyType, final Principal[] issuers)
	{
		return delegate.getClientAliases(keyType,issuers);
	}

	@Override
	public String chooseClientAlias(final String[] keyType, final Principal[] issuers, final Socket socket)
	{
		return delegate.chooseClientAlias(keyType,issuers,socket);
	}

	@Override
	public String[] getServerAliases(final String keyType, final Principal[] issuers)
	{
		return delegate.getServerAliases(keyType,issuers);
	}

	@Override
	public X509Certificate[] getCertificateChain(final String alias)
	{
		return delegate.getCertificateChain(alias);
	}

	@Override
	public PrivateKey getPrivateKey(final String alias)
	{
		return delegate.getPrivateKey(alias);
	}
}
