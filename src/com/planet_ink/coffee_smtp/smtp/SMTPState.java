package com.planet_ink.coffee_smtp.smtp;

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
import java.io.*;
import java.net.*;
import java.util.*;

import com.planet_ink.coffee_smtp.interfaces.MailStore;
import com.planet_ink.coffee_smtp.server.MailServer;

import javax.net.ssl.SSLContext;

/**
 * The session state accumulated during a single SMTP
 * connection.
 *
 * @author Bo Zimmerman
 */
public class SMTPState
{
	/**
	 * the SMTP line terminator, used by every reply
	 */
	public final static String	CR	= "\r\n";

	private final MailServer			server;
	private final String				logName;
	private Socket						sock		= null;
	private BufferedReader				reader		= null;
	private PrintWriter					writer		= null;
	private String						domain		= null;
	private boolean						smtputf8	= false;
	private boolean						requiretls	= false;
	private String						from		= null;
	private Vector<String>				to			= null;
	private String						ret			= null;
	private String						envid		= null;
	private Vector<String>				notifyList	= null;
	private Vector<String>				orcptList	= null;
	private boolean						dataMode	= false;
	private StringBuffer				data		= null;
	private boolean						bdatMode	= false;
	private boolean						authMode	= false;
	private String						authMech	= null;
	private int							authStep	= 0;
	private final Vector<String>		authLines	= new Vector<String>(3);
	private boolean						authorized	= false;
	private String						authzdUser	= null;
	private String						authUser	= null;
	private int							failures	= 0;
	private int							msgsSent	= 0;

	/**
	 * Constructs the session state for one connection.
	 *
	 * @param server the mail server hosting this session
	 * @param logName the thread log name for logging
	 */
	public SMTPState(final MailServer server, final String logName)
	{
		this.server=server;
		this.logName=logName;
	}

	/**
	 * Establishes, or re-establishes after a STARTTLS
	 * upgrade, this sessions streams from the given socket.
	 * Any existing streams are NOT closed here; only the
	 * session loop knows whether that is safe.
	 *
	 * @param sock the connected socket to derive streams from
	 */
	public void setStreams(final Socket sock)
	{
		try
		{
			this.sock=sock;
			writer=new PrintWriter(new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(),"ISO-8859-1")));
			reader=new BufferedReader(new InputStreamReader(sock.getInputStream(),"ISO-8859-1"));
		}
		catch(final IOException e)
		{
			this.sock=sock;
			writer=null;
			reader=null;
		}
	}

	/**
	 * Returns the connected socket, which STARTTLS may replace mid-session.
	 *
	 * @return the current connection socket
	 */
	public Socket getConnection()
	{
		return sock;
	}

	/**
	 * Returns the session's line reader over the socket.
	 *
	 * @return the current connection input stream reader
	 */
	public BufferedReader getReader()
	{
		return reader;
	}

	/**
	 * Returns the session's response writer over the socket.
	 *
	 * @return the current connection output stream writer
	 */
	public PrintWriter getWriter()
	{
		return writer;
	}

	/**
	 * Returns the client's announced HELO or EHLO domain, if it announced one.
	 *
	 * @return the client's announced HELO or EHLO domain, or null
	 */
	public String getDomain()
	{
		return domain;
	}

	/**
	 * Returns whether the current transaction was opened with the RFC 6531
	 * SMTPUTF8 parameter, in which case the envelope addresses and headers
	 * may carry UTF-8.
	 *
	 * @return true if SMTPUTF8 was requested for this transaction
	 */
	public boolean isSMTPUTF8()
	{
		return smtputf8;
	}

	/**
	 * Remembers whether the current transaction was opened with the RFC 6531
	 * SMTPUTF8 parameter.
	 *
	 * @param smtputf8 true if the client requested SMTPUTF8
	 */
	public void setSMTPUTF8(final boolean smtputf8)
	{
		this.smtputf8=smtputf8;
	}

	/**
	 * Returns whether the current transaction was opened with the RFC 8689
	 * REQUIRETLS parameter, which tags the message as needing TLS on every
	 * hop of its onward path.
	 *
	 * @return true if REQUIRETLS was requested for this transaction
	 */
	public boolean isRequireTLS()
	{
		return requiretls;
	}

	/**
	 * Remembers whether the current transaction was opened with the RFC 8689
	 * REQUIRETLS parameter.
	 *
	 * @param requiretls true if the client requested REQUIRETLS
	 */
	public void setRequireTLS(final boolean requiretls)
	{
		this.requiretls=requiretls;
	}

	/**
	 * Remembers the client's announced HELO or EHLO domain.
	 *
	 * @param domain the newly announced helo domain
	 */
	public void setDomain(final String domain)
	{
		this.domain=domain;
	}

	/**
	 * Returns the pending envelope sender, or null before MAIL.
	 *
	 * @return the pending envelope sender address, or null
	 */
	public String getFrom()
	{
		return from;
	}

	/**
	 * Remembers the envelope sender accepted by MAIL FROM.
	 *
	 * @param from the newly accepted envelope sender address
	 */
	public void setFrom(final String from)
	{
		this.from=from;
	}

	/**
	 * Returns the accepted recipients of the current transaction, or null.
	 *
	 * @return the pending envelope recipient addresses, or null
	 */
	public Vector<String> getRecipients()
	{
		return to;
	}

	/**
	 * Replaces the accepted recipient list of the current transaction.
	 *
	 * @param to the newly pending envelope recipient addresses
	 */
	public void setRecipients(final Vector<String> to)
	{
		this.to=to;
	}

	/**
	 * Adds one accepted envelope recipient address, along
	 * with any DSN request parameters given on its RCPT TO
	 * command, keeping all three lists in step.
	 *
	 * @param addr the recipient address, such as "tom@b.com"
	 * @param notify the RFC 3461 NOTIFY parameter value, or null
	 * @param orcpt the RFC 3461 ORCPT parameter value, or null
	 */
	public void addRecipient(final String addr, final String notify, final String orcpt)
	{
		if(to==null)
			to=new Vector<String>();
		if(notifyList==null)
			notifyList=new Vector<String>();
		if(orcptList==null)
			orcptList=new Vector<String>();
		to.addElement(addr);
		notifyList.addElement(notify);
		orcptList.addElement(orcpt);
	}

	/**
	 * Returns the per-recipient NOTIFY parameters, or null when none were given.
	 *
	 * @return the RFC 3461 NOTIFY values of the pending recipients, in order
	 */
	public Vector<String> getRecipientsNotify()
	{
		return notifyList;
	}

	/**
	 * Returns the per-recipient ORCPT parameters, or null when none were given.
	 *
	 * @return the RFC 3461 ORCPT values of the pending recipients, in order
	 */
	public Vector<String> getRecipientsOrcpt()
	{
		return orcptList;
	}

	/**
	 * Returns the transaction's RET parameter, or null when not negotiated.
	 *
	 * @return the RFC 3461 RET parameter value of the pending transaction, or null
	 */
	public String getRet()
	{
		return ret;
	}

	/**
	 * Remembers the transaction's RET parameter.
	 *
	 * @param ret the RFC 3461 RET parameter value: FULL or HDRS
	 */
	public void setRet(final String ret)
	{
		this.ret=ret;
	}

	/**
	 * Returns the transaction's ENVID parameter, or null when not negotiated.
	 *
	 * @return the RFC 3461 ENVID parameter value of the pending transaction, or null
	 */
	public String getEnvid()
	{
		return envid;
	}

	/**
	 * Remembers the transaction's ENVID parameter.
	 *
	 * @param envid the RFC 3461 ENVID parameter value
	 */
	public void setEnvid(final String envid)
	{
		this.envid=envid;
	}

	/**
	 * Forgets the RFC 3461 DSN request parameters of the
	 * pending transaction, as at the end of a committed
	 * transaction or on RSET
	 */
	public void resetDSN()
	{
		ret=null;
		envid=null;
		notifyList=null;
		orcptList=null;
	}

	/**
	 * Returns true while a DATA session is collecting message lines.
	 *
	 * @return true if a DATA session is collecting message data
	 */
	public boolean isDataMode()
	{
		return dataMode;
	}

	/**
	 * Toggles DATA line collection for the session loop.
	 *
	 * @param dataMode true to collect message data lines
	 */
	public void setDataMode(final boolean dataMode)
	{
		this.dataMode=dataMode;
	}

	/**
	 * Returns true if BDAT chunks have arrived in this transaction.
	 *
	 * @return true if RFC 3030 BDAT chunks were received this transaction
	 */
	public boolean isBDATMode()
	{
		return bdatMode;
	}

	/**
	 * Toggles the BDAT chunking flag for the current transaction.
	 *
	 * @param bdatMode true when this transaction uses RFC 3030 chunking
	 */
	public void setBDATMode(final boolean bdatMode)
	{
		this.bdatMode=bdatMode;
	}

	/**
	 * Returns the message buffer accumulated by DATA or BDAT, or null.
	 *
	 * @return the data collected during a DATA session, or null
	 */
	public StringBuffer getData()
	{
		return data;
	}

	/**
	 * Appends one collected DATA message line, up to the
	 * configured maximum message size.
	 *
	 * @param s the message line as received on the wire
	 */
	public void appendDataLine(final String s)
	{
		if(data==null)
			data=new StringBuffer("");
		final String line=(s.startsWith("."))?s.substring(1):s;
		if(data.length()<server.getMaxMsgSize())
			data.append(line).append(SMTPState.CR);
	}

	/**
	 * Appends a piece of RFC 3030 binary-mode message data
	 * verbatim, up to the configured maximum message size.
	 *
	 * @param chunk the raw chunk octets to append
	 */
	public void appendDataChunk(final String chunk)
	{
		if(data==null)
			data=new StringBuffer("");
		final int remaining=((int)server.getMaxMsgSize())-data.length();
		if(remaining<=0)
			return;
		if(chunk.length()<=remaining)
			data.append(chunk);
		else
			data.append(chunk.substring(0,remaining));
	}

	/**
	 * Forgets the accumulated message data collected by DATA or BDAT
	 */
	public void clearData()
	{
		data=null;
	}

	/**
	 * Counts one policy failure (a store-rejected sender or
	 * recipient), and reports whether the session reached the
	 * three-strike disconnect threshold.
	 *
	 * @return true if this was the third strike, which drops the session
	 */
	public boolean policyFailure()
	{
		return (++failures)==3;
	}

	/**
	 * Returns true while AUTH is collecting credential lines.
	 *
	 * @return true if this session is collecting AUTH response lines
	 */
	public boolean isAuthMode()
	{
		return authMode;
	}

	/**
	 * Toggles AUTH's per-line credential collection mode.
	 *
	 * @param authMode true to collect AUTH command response lines
	 */
	public void setAuthMode(final boolean authMode)
	{
		this.authMode=authMode;
	}

	/**
	 * Returns the AUTH mechanism in progress, or null.
	 *
	 * @return the AUTH mechanism being negotiated, or null
	 */
	public String getAuthMech()
	{
		return authMech;
	}

	/**
	 * Remembers the AUTH mechanism announced by the client.
	 *
	 * @param authMech the AUTH mechanism being negotiated
	 */
	public void setAuthMech(final String authMech)
	{
		this.authMech=authMech;
	}

	/**
	 * Returns the AUTH prompt step for the LOGIN/PLAIN flows.
	 *
	 * @return which prompt round of an AUTH LOGIN/PLAIN negotiation is pending
	 */
	public int getAuthStep()
	{
		return authStep;
	}

	/**
	 * Remembers the AUTH prompt step for the LOGIN/PLAIN flows.
	 *
	 * @param authStep which prompt round of an AUTH negotiation is pending
	 */
	public void setAuthStep(final int authStep)
	{
		this.authStep=authStep;
	}

	/**
	 * Returns the raw AUTH response lines collected so far.
	 *
	 * @return the AUTH response lines collected so far
	 */
	public Vector<String> getAuthLines()
	{
		return authLines;
	}

	/**
	 * Appends one collected AUTH response line, up to a sane
	 * size cap.
	 *
	 * @param s the response line as received on the wire
	 */
	public void appendAuthLine(final String s)
	{
		int total=0;
		for(int i=0;i<authLines.size();i++)
			total+=authLines.elementAt(i).length();
		if(total<4096)
			authLines.addElement(s);
	}

	/**
	 * Forgets any AUTH response lines collected so far
	 */
	public void clearAuthLines()
	{
		authLines.clear();
	}

	/**
	 * Returns true after a successful AUTH.
	 *
	 * @return true if this session has successfully authenticated
	 */
	public boolean isAuthorized()
	{
		return authorized;
	}

	/**
	 * Marks the session as successfully authenticated.
	 *
	 * @param authorized true once a successful AUTH is complete
	 */
	public void setAuthorized(final boolean authorized)
	{
		this.authorized=authorized;
	}

	/**
	 * Returns the authenticated user, or null before AUTH succeeds.
	 *
	 * @return the authenticated user name, or null if none
	 */
	public String getAuthorizedUser()
	{
		return authzdUser;
	}

	/**
	 * Remembers the authenticated user.
	 *
	 * @param authorizedUser the authenticated user name, or null
	 */
	public void setAuthorizedUser(final String authorizedUser)
	{
		this.authzdUser=authorizedUser;
	}

	/**
	 * Returns the username for the pending LOGIN prompt round, or null.
	 *
	 * @return the user name submitted in a pending AUTH LOGIN round, or null
	 */
	public String getAuthUser()
	{
		return authUser;
	}

	/**
	 * Remembers the username for the pending LOGIN prompt round.
	 *
	 * @param authUser the user name submitted in a pending AUTH LOGIN round
	 */
	public void setAuthUser(final String authUser)
	{
		this.authUser=authUser;
	}

	/**
	 * Returns the number of messages accepted for delivery this session.
	 *
	 * @return the number of messages accepted for delivery this session
	 */
	public int getMsgsSent()
	{
		return msgsSent;
	}

	/**
	 * Counts one message accepted for delivery this session.
	 */
	public void sentOneMsg()
	{
		msgsSent++;
	}

	/**
	 * Forgets the mail transaction state as RSET does: pending
	 * sender, recipients, collected data, and DATA mode all
	 * return to their not-sent-yet state.
	 */
	public void resetTransaction()
	{
		dataMode=false;
		bdatMode=false;
		from=null;
		to=null;
		resetDSN();
		smtputf8=false;
		requiretls=false;
		data=null;
	}

	/**
	 * Forgets ALL session state, as RFC 3207 demands after a
	 * successful STARTTLS: everything resetTransaction forgets,
	 * plus the announced helo domain.
	 */
	public void resetAfterTLS()
	{
		resetTransaction();
		domain=null;
		clearAuthLines();
		authMode=false;
		authMech=null;
		authStep=0;
	}

	/**
	 * Returns the configured server domain name.
	 *
	 * @return the mail server's configured domain name
	 */
	public String domainName()
	{
		return server.domainName();
	}

	/**
	 * Returns the server's local host name, or unknown on failures.
	 *
	 * @return the server's local host name, or "unknown" on socket failure
	 */
	public String localHostName()
	{
		try
		{
			return sock.getLocalAddress().getHostName();
		}
		catch(final Exception e)
		{
			return "unknown";
		}
	}

	/**
	 * Returns the client's connected host name, or unknown on failures.
	 *
	 * @return the client's host name, or "unknown" on socket failure
	 */
	public String clientHostName()
	{
		try
		{
			return sock.getInetAddress().getHostName();
		}
		catch(final Exception e)
		{
			return "unknown";
		}
	}

	/**
	 * Returns the client's connected IP address, or unknown on failures.
	 *
	 * @return the client's IP address, or "unknown" on socket failure
	 */
	public String clientHostAddress()
	{
		try
		{
			return sock.getInetAddress().getHostAddress();
		}
		catch(final Exception e)
		{
			return "unknown";
		}
	}

	/**
	 * Returns the configured maximum message size.
	 *
	 * @return the maximum accepted message size in bytes
	 */
	public long getMaxMsgSize()
	{
		return server.getMaxMsgSize();
	}

	/**
	 * Returns the configured per-mailbox message quota.
	 *
	 * @return the maximum accepted messages per mailbox, or 0 for unlimited
	 */
	public int getMaxMsgs()
	{
		return server.getMaxMsgs();
	}

	/**
	 * Returns the STARTTLS SSLContext, or null when TLS is unavailable.
	 *
	 * @return the TLS context, or null if no keystore was configured
	 */
	public SSLContext getSSLContext()
	{
		return server.getSSLContext();
	}

	/**
	 * Returns true when SSLREQUIRED demands TLS before MAIL.
	 *
	 * @return true when mail requires a TLS-upgraded session
	 */
	public boolean isSSLRequired()
	{
		return server.isSSLRequired();
	}

	/**
	 * Returns the MailStore to which deliveries are made.
	 *
	 * @return the servers MailStore policy plugin
	 */
	public MailStore getStore()
	{
		return server.getMailStore();
	}

	/**
	 * Returns the server version string for Received headers.
	 *
	 * @return the servers version string for banners
	 */
	public String getServerVersion()
	{
		return MailServer.ServerVersionString;
	}

	/**
	 * Returns true when DEBUG logging is enabled for the session.
	 *
	 * @return true if the server is configured for debug logging
	 */
	public boolean isDebug()
	{
		return server.isDebugging();
	}

	/**
	 * Returns the session's log thread name.
	 *
	 * @return the session's log thread name
	 */
	public String getLogName()
	{
		return logName;
	}

	/**
	 * Logs a debug message on the sessions log name.
	 *
	 * @param msg the message to debug-log
	 */
	public void debugOut(final String msg)
	{
		com.planet_ink.coffee_common.logging.Log.debugOut(logName,msg);
	}

	/**
	 * Turns a MailStore hook response into a safe SMTP reply
	 * line.  A null or empty response means the store made no
	 * special response, and the default caller reply should be
	 * used, so this returns null. 
	 *
	 * @param resp the response given by a MailStore hook
	 * @param forDescr a description of the hook, for logging
	 * @param failSafeResp the error reply to use for a malformed response
	 * @return the SMTP response line, or null for default handling
	 */
	public String normalizeResponse(final String resp, final String forDescr, final String failSafeResp)
	{
		if(resp==null)
			return null;
		String s=resp.trim().replace('\r',' ').replace('\n',' ').trim();
		if(s.length()==0)
			return null;
		if(s.length()>500)
			s=s.substring(0,500);
		if((s.length()>=3)
		&&(s.charAt(0)>='2')
		&&(s.charAt(0)<='5')
		&&Character.isDigit(s.charAt(1))
		&&Character.isDigit(s.charAt(2)))
			return s;
		com.planet_ink.coffee_common.logging.Log.errOut(logName,"MailStore returned an improper "+forDescr+" response: "+resp);
		return failSafeResp;
	}
}
