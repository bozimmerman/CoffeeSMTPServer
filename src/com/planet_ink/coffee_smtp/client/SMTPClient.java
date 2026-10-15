package com.planet_ink.coffee_smtp.client;

import java.net.*;
import java.io.*;
import java.util.*;

import javax.naming.*;
import javax.naming.directory.*;

import com.planet_ink.coffee_common.logging.Log;
import com.planet_ink.coffee_smtp.util.SMTPUtil;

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
 * A generic SMTP client, for sending outbound mail.
 * This class was formerly an integrated part of CoffeeMud, where it
 * was exposed through com.planet_ink.coffee_mud.Libraries.SMTPClient;
 * it is now detached and exists entirely independently.  It handles:
 * connection to an email server, MX record lookups for direct
 * delivery, SMTP AUTH (login and plain authentication), and full
 * SMTP/ESMTP sending, as its own little client library.
 *
 * @author Bo Zimmerman
 */
public class SMTPClient
{
	/**
	 * Default port number
	 */
	public static final int DEFAULT_PORT = 25;
	/**
	 * network end of line
	 */
	public static final String EOL = "\r\n";
	/**
	 * default timeout
	 */
	public static final int DEFAULT_TIMEOUT=10000;

	/**
	 * set to true to silently disable all sending (the DisFlag replacement)
	 */
	private static volatile boolean disabled = false;
	/**
	 * set to true to turn on verbose protocol debugging
	 */
	private static volatile boolean debugFlag = false;
	/**
	 * the host or domain name this client presents itself as, or "" for auto-detect
	 */
	private static volatile String	 myDomain = "";

	/**
	 * Reply buffer
	 */
	BufferedReader reply = null;
	/**
	 * Send writer
	 */
	PrintWriter send = null;
	/**
	 * Socket to use
	 */
	Socket sock = null;

	private SMTPHostAuth auth = null;

	Attribute doMXLookup(final String hostName)
	{
		try
		{
			final Hashtable<String,String> env = new Hashtable<String,String>();
			env.put("java.naming.factory.initial",
					"com.sun.jndi.dns.DnsContextFactory");
			final DirContext ictx = new InitialDirContext( env );
			final Attributes attrs = ictx.getAttributes( hostName, new String[] { "MX" });
			final Attribute attr = attrs.get( "MX" );
			if( attr == null )
				return( null );
			return( attr );
		}
		catch(final javax.naming.NamingException x)
		{
		}
		return null;
	}

	/**
	 * Sets whether all outbound mail sending is globally disabled.
	 * When disabled, all send methods return false without touching
	 * the network.
	 *
	 * @param disabled true to disable outbound sending, false to enable
	 */
	public static final void setDisabled(final boolean disabled)
	{
		SMTPClient.disabled=disabled;
	}

	/**
	 * whether all outbound sending is disabled
	 */
	public static final boolean isDisabled()
	{
		return disabled;
	}

	/**
	 * Sets whether verbose protocol debugging is turned on.
	 *
	 * @param debugFlag true for verbose, false for quiet
	 */
	public static final void setDebugFlag(final boolean debugFlag)
	{
		SMTPClient.debugFlag=debugFlag;
	}

	/**
	 * whether verbose protocol debugging is turned on
	 */
	public static final boolean isDebugging()
	{
		return debugFlag;
	}

	/**
	 * Sets the domain name this client presents itself as in
	 * HELO/EHLO and from: addresses.  If never set, the local
	 * host name is used.
	 *
	 * @param domain the domain this client represents
	 */
	public static final void setMyDomain(final String domain)
	{
		SMTPClient.myDomain=(domain==null)?"":domain.trim();
	}

	private static final String getMyDomain()
	{
		if(myDomain.length()>0)
			return myDomain;
		try
		{
			return InetAddress.getLocalHost().getHostName();
		}
		catch(final Exception e)
		{
			return "localhost";
		}
	}

	/**
	 * Returns an SMTPClient connection to the given server,
	 * possibly after an MX lookup.
	 *
	 * @param SMTPServerInfo the host to connect to.
	 * @param port the port to connect to.
	 * @return the new client connection
	 * @throws UnknownHostException the host was unknown
	 * @throws IOException a socket error
	 */
	public static SMTPClient getClient(final String SMTPServerInfo, final int port)
		throws UnknownHostException,IOException
	{
		return new SMTPClient(SMTPServerInfo,port);
	}

	/**
	 * Returns an SMTPClient connection connected to the mail
	 * exchange server for the given email address, as determined
	 * by dns MX lookups.
	 *
	 * @param emailAddress the email address to send to, or destination domain
	 * @return the new client connection
	 * @throws IOException a socket error
	 */
	public static SMTPClient getClient(final String emailAddress)
		throws IOException
	{
		return new SMTPClient(emailAddress);
	}

	/**
	 * Create a SMTP object pointing to the specified host
	 *
	 * @param SMTPServerInfo the host to connect to.
	 * @param port the port to connect to.
	 * @throws UnknownHostException the host was unknown
	 * @throws IOException a socket error
	 */
	public SMTPClient( final String SMTPServerInfo, int port) throws UnknownHostException,IOException
	{
		auth = new SMTPHostAuth(SMTPServerInfo);
		final int portIndex=auth.host.lastIndexOf(':');
		if(portIndex>0)
		{
			port=SMTPUtil.parseInt(auth.host.substring(portIndex+1),port);
			auth.host=auth.host.substring(0,portIndex);
		}
		sock = new Socket( auth.getHost(), port );
		reply = new BufferedReader(new InputStreamReader(sock.getInputStream()));
		sock.setSoTimeout(DEFAULT_TIMEOUT);
		send = new PrintWriter( sock.getOutputStream() );
		String rstr = reply.readLine();
		if(debugFlag)
			Log.debugOut("SMTPClient",rstr);
		if ((rstr==null)||(!rstr.startsWith("220"))) throw new IOException("No 220 greeting: "+rstr);
		while (rstr.indexOf('-') == 3)
		{
			rstr = reply.readLine();
			if(debugFlag)
				Log.debugOut("SMTPClient",rstr);
			if (!rstr.startsWith("220")) throw new IOException("No 220 greeting: "+rstr);
		}
	}

	public SMTPClient(final String emailAddress) throws IOException
	{
		if(!isValidEmailAddress(emailAddress))
			throw new IOException("Malformed email address");
		final int x=emailAddress.indexOf('@');
		final String domain=emailAddress.substring(x+1).trim();
		final Vector<String> addys=new Vector<String>();
		final Attribute mx=doMXLookup(domain);
		boolean connected=false;
		try
		{
			if((mx!=null)&&(mx.size()>0))
			for(final NamingEnumeration<?> e=mx.getAll();e.hasMore();)
				addys.addElement((String)e.next());
		}
		catch(final javax.naming.NamingException ne)
		{
		}
		if(addys.size()==0)
			addys.addElement(domain);
		for (String hostid : addys)
		{
			final int y=hostid.lastIndexOf(' ');
			if(y>=0)
				hostid=hostid.substring(y+1).trim();
			try
			{
				sock = new Socket( hostid, DEFAULT_PORT );
				reply = new BufferedReader(new InputStreamReader(sock.getInputStream()));
				sock.setSoTimeout(DEFAULT_TIMEOUT);
				send = new PrintWriter( sock.getOutputStream() );
				String rstr = reply.readLine();
				if(debugFlag)
					Log.debugOut("SMTPClient",rstr);
				if ((rstr==null)||(!rstr.startsWith("220"))) throw new IOException("No 220 greeting: "+rstr);
				while (rstr.indexOf('-') == 3)
				{
					rstr = reply.readLine();
					if(debugFlag)
						Log.debugOut("SMTPClient",rstr);
					if (!rstr.startsWith("220")) throw new IOException("No 220 greeting: "+rstr);
				}
				connected=true;
				break;
			}
			catch(final Exception ex)
			{
				// just try the next one.
			}
		}
		if(!connected)
			throw new IOException("Unable to connect to '"+domain+"'.");
	}

	/**
	 * Attempts to connect to the given email server and send
	 * the given email to the given target address.
	 *
	 * @param SMTPServerInfo the smarthost, or "" for direct MX lookup
	 * @param from the from email address
	 * @param replyTo the reply-to email address
	 * @param to the target email address
	 * @param subject the subject of the message
	 * @param message the message itself
	 * @return true if the email was sent, false otherwise
	 */
	public static boolean sendIfPossible(final String SMTPServerInfo,
								   final String from,
								   final String replyTo,
								   final String to,
								   final String subject,
								   final String message)
	{
		if(disabled)
		{
			Log.debugOut("SMTPClient", "Message not sent: "+from+"/"+replyTo+"/"+to+"/"+to+"/"+subject+"/"+message);
			return false;
		}
		try
		{
			final SMTPClient SC;
			if(SMTPServerInfo.length()>0)
				SC=new SMTPClient(SMTPServerInfo,DEFAULT_PORT);
			else
				SC=new SMTPClient(to);
			SC.sendMessage(from,
							replyTo,
							to,
							to,
							subject,
							message);
			return true;
		}
		catch(final Exception ioe)
		{
		}
		return false;
	}

	/**
	 * private constants for chars that are valid in email addy names
	 */
	private final static String EMAIL_VALID_LOCAL_CHARS="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!#$%&'*+-/=?^_`{|}~.";
	/**
	 * private constants for chars that are valid in email addy domain names
	 */
	private final static String EMAIL_VALID_DOMAIN_CHARS="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-.";

	/*
	 * Checks to see if the given string is a valid email address.
	 * @param addy the email address
	 * @return true if all is good, false otherwise.
	 */
	public boolean isValidEmailAddress(final String addy)
	{
		return getEmailAddressError(addy)<0;
	}

	/*
	 * Checks to see if the given string is a valid email address.
	 * If it is not, it returns the location from 0-length+1 where
	 * the problem occurs.
	 * @param addy the email address
	 * @return -1, or the location of the error from 0-length+1
	 */
	private int getEmailAddressError(final String addy)
	{
		if(addy==null)
			return 0;
		final int x=addy.indexOf('@');
		if(x<0)
			return addy.length();
		final String localPart=addy.substring(0,x).trim();
		final String network=addy.substring(x+1);
		if(localPart.length()==0)
			return x;
		if(network.length()==0)
			return addy.length();
		if((localPart.startsWith("\"")&&localPart.endsWith("\"")))
		{
			final int z=localPart.substring(1,localPart.length()-1).indexOf("\"");
			if(z>=0)
				return 1+z;
		}
		else
		for(int l=0;l<localPart.length();l++)
		{
			if(EMAIL_VALID_LOCAL_CHARS.indexOf(localPart.charAt(l))<0)
				return l;
		}
		if(localPart.startsWith("."))
			return 0;
		if(localPart.endsWith("."))
			return x-1;
		if(localPart.length()>64)
			return x;
		for(int l=0;l<network.length();l++)
		{
			if(EMAIL_VALID_DOMAIN_CHARS.indexOf(network.charAt(l))<0)
				return x+1+l;
		}
		if(network.startsWith("-"))
			return x+1;
		if(network.endsWith("-"))
			return addy.length();
		if(network.startsWith("."))
			return x+1;
		if(network.length()>255)
			return addy.length();
		return -1;
	}

	public void sendLine(final String sstr)
	{
		if(debugFlag)
			Log.debugOut("SMTPClient",sstr);
		send.print(sstr);
		send.print(EOL);
		send.flush();
	}

	/**
	 * Send a message
	 * Usage:  Mailer.sendmsg(S, From, To, Subject, Message);
	 *
	 * @param froaddress  Address sending from
	 * @param reply_address Address reply to
	 * @param to_address Address sending to
	 * @param mockto_address Address sending to
	 * @param subject Subject line
	 * @param message Message content
	 * @throws IOException a socket error
	 */
	public synchronized void sendMessage(String froaddress,
										 String reply_address,
										 String to_address,
										 final String mockto_address,
										 final String subject,
										 String message)
		throws IOException
	{
		froaddress=froaddress.replace(' ','_');
		reply_address=reply_address.replace(' ','_');
		to_address=to_address.replace(' ','_');

		if(disabled)
		{
			Log.debugOut("SMTPClient", "Message not sent: "+froaddress+"/"+reply_address+"/"+to_address+"/"+mockto_address+"/"+subject+"/"+message);
			return;
		}

		String rstr;
		final StringBuffer fixMsgBuf=new StringBuffer(message);
		for(int f=0;f<fixMsgBuf.length();f++)
		{
			if((fixMsgBuf.charAt(f)=='\n')
			&&(f>0)
			&&(fixMsgBuf.charAt(f-1)!='\r'))
			{
				if((f<fixMsgBuf.length()-1)&&(fixMsgBuf.charAt(f+1)=='\r'))
				{
					fixMsgBuf.setCharAt(f,'\r');
					fixMsgBuf.setCharAt(f+1,'\n');
				}
				else
				{
					fixMsgBuf.insert(f,'\r');
					f++;
				}
			}
			else
			if((fixMsgBuf.charAt(f)=='\r')
			&&(f<fixMsgBuf.length()-1)
			&&(fixMsgBuf.charAt(f+1)!='\n'))
			{
				if((f>0)&&(fixMsgBuf.charAt(f-1)=='\n'))
				{
					fixMsgBuf.setCharAt(f-1,'\r');
					fixMsgBuf.setCharAt(f,'\n');
				}
				else
				{
					fixMsgBuf.insert(f+1,'\n');
					f++;
				}
			}
		}
		message=fixMsgBuf.toString();

		final String host = getMyDomain();
		if((auth != null) && (auth.getAuthType().length()>0))
			sendLine("EHLO " + host);
		else
			sendLine("HELO " + host);
		rstr = reply.readLine();
		if(debugFlag)
			Log.debugOut("SMTPClient",rstr);
		if ((rstr==null)||(!rstr.startsWith("250")))
			throw new IOException("Protocol error: "+rstr);

		if((auth != null) && (auth.getAuthType().length()>0))
		{
			if(auth.getAuthType().equalsIgnoreCase("login"))
				sendLine("AUTH " + auth.getAuthType()+" "+auth.getLogin());
			else
				sendLine("AUTH " + auth.getAuthType());
			while(rstr.startsWith("250"))
				rstr = reply.readLine();
			if(debugFlag)
				Log.debugOut("SMTPClient",rstr);
			if (!rstr.startsWith("334")) throw new IOException("Protocol error: "+rstr);
			if(auth.getAuthType().equalsIgnoreCase("plain"))
				sendLine(auth.getPlainLogin());
			else
			if(auth.getAuthType().equalsIgnoreCase("login"))
				sendLine(auth.getPassword());
			rstr = reply.readLine();
			if(debugFlag)
				Log.debugOut("SMTPClient",rstr);
			if ((rstr==null)||(!rstr.startsWith("235")))
				throw new IOException("Protocol error: "+rstr);
		}
		sendLine("MAIL FROM:<" + froaddress+">");
		rstr = reply.readLine();
		if(debugFlag)
			Log.debugOut("SMTPClient",rstr);
		if ((rstr==null)||(!rstr.startsWith("250")))
			throw new IOException("Protocol error: "+rstr);
		sendLine("RCPT TO:<" + to_address+">");
		rstr = reply.readLine();
		if(debugFlag)
			Log.debugOut("SMTPClient",rstr);
		if ((rstr==null)||(!rstr.startsWith("250")))
			throw new IOException("Protocol error: "+rstr);
		sendLine("DATA");
		rstr = reply.readLine();
		if(debugFlag)
			Log.debugOut("SMTPClient",rstr);
		if ((rstr==null)||(!rstr.startsWith("354")))
			throw new IOException("Protocol error: "+rstr);
		sendLine("MIME-Version: 1.0");
		if((message.indexOf("<HTML>")>=0)&&(message.indexOf("</HTML>")>=0))
			sendLine("Content-Type: text/html");
		else
			sendLine("Content-Type: text/plain; charset=iso-8859-1");
		sendLine("Content-Transfer-Encoding: 7bit");
		sendLine("Date: " + SMTPUtil.smtpDateNow());
		sendLine("From: " + froaddress);
		sendLine("Subject: " + subject);
		sendLine("Sender: " + froaddress);
		sendLine("Reply-To: " + reply_address);
		sendLine("To: " + mockto_address);

		// Sending a blank line ends the header part.
		send.print(EOL);

		// Now send the message proper
		sendLine(message);
		sendLine(".");

		rstr = reply.readLine();
		if(debugFlag)
			Log.debugOut("SMTPClient",rstr);
		if (!rstr.startsWith("250"))
			throw new IOException("Protocol error: "+rstr);
	}

	/**
	 * return members of a list on an email server.
	 * 250-First Last [emailaddress]\r
	 * Usage:  List=Mailer.getListMembers(List);
	 *
	 * @param list member list
	 * @return String List of members
	 * @throws IOException a socket error
	 */
	public synchronized String getListMembers( final String list) throws IOException
	{

		String sendString;

		InetAddress local;
		try
		{
		  local = InetAddress.getLocalHost();
		}
		catch (final UnknownHostException ioe)
		{
		  System.err.println("No local IP address found - is your network up?");
		  throw ioe;
		}
		final String host = local.getHostName();
		send.print("HELO " + host);
		send.print(EOL);
		send.flush();
		String rstr = reply.readLine();
		if (!rstr.startsWith("250")) throw new IOException("Protocol error: "+rstr);
		sendString = "EXPN " + list ;
		send.print(sendString);
		send.print(EOL);
		send.flush();
		rstr="";
		try
		{
			while(true)
			{
				rstr+=reply.readLine();
				sock.setSoTimeout(1000);
			}
		}
		catch(final java.io.InterruptedIOException x)
		{ // not really an error, just a control break
		}
		sock.setSoTimeout(DEFAULT_TIMEOUT);
		if (!rstr.startsWith("250")) throw new IOException("Protocol error: "+rstr);
		return rstr;
	}

	/**
	 * close this socket
	 * Usage:  this.close();
	 */
	public void close()
	{
	  try
	  {
		send.print("QUIT");
		send.print(EOL);
		send.flush();
		sock.close();
	  }
	  catch (final IOException ioe)
	  {
		// As though there's anything I can dof about it now...
	  }
	}

	/**
	 * close this socket
	 * Usage:  finalize();
	 */
	@Override
	protected void finalize() throws Throwable
	{
		this.close();
		super.finalize();
	}

	private class SMTPHostAuth
	{
		public SMTPHostAuth(final String unparsedServerInfo)
		{
			final List<String> info=SMTPUtil.parseCommas(unparsedServerInfo);
			if(info.size()==0)
				return;
			host = info.remove(0);
			if((info.size()==0)||(host.length()==0))
				return;
			final String s=info.get(0);
			if(s.equalsIgnoreCase("plain")||s.equalsIgnoreCase("login"))
				authType=info.remove(0).toUpperCase().trim();
			else
				authType="PLAIN";
			if(info.size()==0)
			{
				authType="";
				return;
			}
			login=info.remove(0);
			if(info.size()==0)
				return;
			password=info.remove(0);
		}

		private String	host		= "";
		private String	authType	= "";
		private String	login		= "";
		private String	password	= "";

		public String getHost()
		{
			return host;
		}

		public String getAuthType()
		{
			return authType;
		}

		public String getPlainLogin()
		{
			final byte[] buffer = new byte[2 + login.length() + password.length()];
			int bufDex=0;
			buffer[bufDex++]=0;
			for(int i=0;i<login.length();i++)
				buffer[bufDex++]=(byte)login.charAt(i);
			buffer[bufDex++]=0;
			for(int i=0;i<password.length();i++)
				buffer[bufDex++]=(byte)password.charAt(i);
			return Base64.getEncoder().encodeToString(buffer);
		}

		public String getLogin()
		{
			final byte[] buffer = new byte[login.length()];
			int bufDex=0;
			for(int i=0;i<login.length();i++)
				buffer[bufDex++]=(byte)login.charAt(i);
			return Base64.getEncoder().encodeToString(buffer);
		}

		public String getPassword()
		{
			final byte[] buffer = new byte[password.length()];
			int bufDex=0;
			for(int i=0;i<password.length();i++)
				buffer[bufDex++]=(byte)password.charAt(i);
			return Base64.getEncoder().encodeToString(buffer);
		}
	}
}
