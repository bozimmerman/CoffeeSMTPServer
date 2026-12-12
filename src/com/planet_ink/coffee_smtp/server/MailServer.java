package com.planet_ink.coffee_smtp.server;

import java.io.IOException;
import java.net.*;
import java.util.concurrent.*;

import javax.net.ssl.SSLContext;

import com.planet_ink.coffee_common.logging.Log;
import com.planet_ink.coffee_smtp.interfaces.MailStore;
import com.planet_ink.coffee_smtp.smtp.SMTPReqProcessor;
import com.planet_ink.coffee_smtp.util.MailServerConfig;
import com.planet_ink.coffee_smtp.util.SMTPSSLContext;
import com.planet_ink.coffee_smtp.util.SMTPThreadFactory;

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
 * This is a generic, stand-alone SMTP mail server.
 *
 * @author Bo Zimmerman
 */
public class MailServer extends Thread implements Runnable
{
	/**
	 * the version number of this standalone server
	 */
	public final static float	HOST_VERSION_MAJOR	=(float)1.5;
	/**
	 * the reverse version number of this standalone server
	 */
	public final static float	HOST_VERSION_MINOR	=(float)1.0;
	/**
	 * the version string reported in the SMTP protocol banner
	 */
	public static final String	ServerVersionString	= "CoffeeSMTPServer/" + HOST_VERSION_MAJOR + "." + HOST_VERSION_MINOR;

	private final MailServerConfig	config;
	private final MailStore			mailStore;
	private volatile SSLContext		sslContext; // null when TLS is disabled
	private volatile long			sslKeystoreStamp	= -1L;
	private volatile ServerSocket	servsock			= null;
	private SMTPThreadFactory		threadFactory;
	private ThreadPoolExecutor		threadPool;
	private boolean					isOK				= false;
	private volatile boolean		shuttingDown		= false;
	private String					domain				= "localhost";
	private int						port				= -1;

	/**
	 * Create a new mail server with the given thread name, configuration,
	 * and mail store.
	 *
	 * @param name the thread name for this server, when run as a thread
	 * @param config the fully loaded configuration
	 * @param mailStore the mail store to deliver mail to
	 */
	public MailServer(final String name, final MailServerConfig config, final MailStore mailStore)
	{
		super(name);
		this.config=config;
		this.mailStore=mailStore;
		this.sslKeystoreStamp=SMTPSSLContext.keystoreStamp(config);
		this.sslContext=SMTPSSLContext.build(config);
		if(sslContext!=null)
			Log.sysOut(getName(),"TLS/SMTP is enabled.");
		else
			Log.sysOut(getName(),"TLS/SMTP is disabled (no SSLKEYSTOREPATH).");
		if(config.isSSLRequired()&&(sslContext==null))
			Log.errOut(getName(),"WARNING: SSLREQUIRED is TRUE, but no SSLKEYSTOREPATH is configured; no mail can be accepted.");
		isOK=initServer();
		final int maxThreads=config.getMaxThreads()>0?config.getMaxThreads():10;
		final int queueSize=256;
		threadPool = new ThreadPoolExecutor(0, maxThreads, 30, TimeUnit.SECONDS,
											new LinkedBlockingQueue<Runnable>(queueSize));
		threadFactory = new SMTPThreadFactory(name);
		threadPool.setThreadFactory(threadFactory);
		if(config.getRequestTimeoutMins()<=0)
			Log.errOut(getName(),"WARNING: REQUESTTIMEOUTMINS is not set; some requests may linger if misbehaved.");
		setDaemon(true);
	}

	/**
	 * Establish whether the given configuration is sufficient
	 * to start this server
	 *
	 * @return true if it is, false if it is not
	 */
	protected boolean initServer()
	{
		if(config.getDomain().length()==0)
		{
			Log.errOut(getName(),"Set your mail.ini parameter: DOMAIN");
			return false;
		}
		if(config.getPort()<=0)
		{
			Log.errOut(getName(),"Set your mail.ini parameter: PORT");
			return false;
		}
		port=config.getPort();
		domain=config.getDomain();
		return true;
	}

	/**
	 * Returns whether this server initialized correctly and is
	 * runnable at all, or whether the underlying configuration is
	 * bunk.
	 *
	 * @return true always, in respect of 25 years of history
	 */
	public boolean isOK()
	{
		return isOK;
	}

	/**
	 * the mail store this server is delivering mail to
	 * 
	 * @return the MailStore
	 */
	public MailStore getMailStore()
	{
		return mailStore;
	}

	/**
	 * the configuration this server is reading from
	 * 
	 * @return the configuration
	 */
	public MailServerConfig getConfig()
	{
		return config;
	}

	/**
	 * the port number this server listens on, or -1 if the
	 * listening socket has not been bound yet (or is closed)
	 * 
	 * @return port number
	 */
	public int getSMTPPort()
	{
		final ServerSocket sock=servsock;
		return (sock==null)?-1:sock.getLocalPort();
	}

	/**
	 * the domain this server delivers mail for
	 * 
	 * @return the domain 
	 */
	public String domainName()
	{
		return domain;
	}

	/**
	 * the maximum size in bytes of a single accepted message
	 * 
	 * @return maximum size in bytes
	 */
	public long getMaxMsgSize()
	{
		final long l=config.getMaxMsgSize();
		if(l<=0)
			return Long.MAX_VALUE;
		return l;
	}

	/**
	 * the maximum number of messages per mail box
	 * 
	 * @return maximum number of messages
	 */
	public int getMaxMsgs()
	{
		return config.getMaxMsgs();
	}

	/**
	 * The global TLS context for this server, built from the
	 * SSLKEYSTORE* configuration settings when the server was
	 * started.  STARTTLS is advertised by the protocol only 
	 * when this returns non-null.
	 *
	 * @return the server SSLContext, or null if TLS is disabled
	 */
	public SSLContext getSSLContext()
	{
		final long stamp=SMTPSSLContext.keystoreStamp(config);
		if(stamp!=sslKeystoreStamp)
		{
			final SSLContext replacement=SMTPSSLContext.build(config);
			sslKeystoreStamp=stamp;
			if(replacement!=null)
			{
				sslContext=replacement;
				Log.sysOut(getName(),"TLS certificate reloaded from "+config.getSSLKeystorePath()+".");
			}
			else
				Log.errOut(getName(),"The keystore changed but could not be loaded; keeping the previous certificate.");
		}
		return sslContext;
	}

	/**
	 * Whether the configuration requires TLS for mail
	 * submission, per the SSLREQUIRED ini setting
	 *
	 * @return true if mail is refused on plain sessions
	 */
	public boolean isSSLRequired()
	{
		return config.isSSLRequired();
	}

	/**
	 * Whether verbose protocol-level debug logging is turned on,
	 * according to the configuration
	 *
	 * @return true if debugging is on, false otherwise
	 */
	public boolean isDebugging()
	{
		return config.isDebugging();
	}

	/**
	 * Sends an SMTP protocol error message on the given socket
	 *
	 * @param sock the socket to write the error message on
	 * @throws IOException when writing the message fails
	 */
	protected void serverDownMessage(final Socket sock) throws IOException
	{
		sock.getOutputStream().write(("421 Server down.. try later.\r\n").getBytes());
		sock.getOutputStream().flush();
	}

	/**
	 * Returns the String version of the socket ip address,
	 * or the word 'unknown'.
	 *
	 * @param sock the socket to get the address from
	 * @return the word 'unknown' or the socket address
	 */
	public static final String getSocketAddress(final Socket sock)
	{
		String address="unknown";
		try
		{
			address=sock.getInetAddress().getHostAddress().trim();
		}
		catch(final Exception e)
		{
		}
		return address;
	}

	/**
	 * The main accept loop: awaiting incoming SMTP requests,
	 * which are then handed to an SMTPReqProcessor on a thread
	 * pool.
	 */
	@Override
	public void run()
	{
		int q_len = 6;
		Socket sock=null;
		boolean serverOK = false;

		if (!isOK)
			return;
		if ((config == null)
		||(config.getDomain().length()==0))
		{
			Log.errOut(getName(),"ERROR: SMTPserver will not run with no properties. Shutting down.");
			isOK = false;
			return;
		}
		if (config.getBacklog() > 0)
			q_len = config.getBacklog();

		InetAddress bindAddr = null;

		if (config.getBind().length() > 0)
		{
			try
			{
				bindAddr = InetAddress.getByName(config.getBind());
			}
			catch (final UnknownHostException e)
			{
				Log.errOut(getName(),"ERROR: Could not bind to address " + config.getBind());
			}
		}

		try
		{
			setName(getName()+"@"+port);
			servsock=new ServerSocket(port, q_len, bindAddr);

			Log.sysOut(getName(),"Started on port: "+port);
			if (bindAddr != null)
				Log.sysOut(getName(),"Bound to: "+bindAddr.toString());

			serverOK = true;

			while(!shuttingDown)
			{
				if (servsock==null) break;
				sock=servsock.accept();
				if(sock != null)
				{
					if(isDebugging())
						Log.debugOut("SMTPserver","Connection received: "+sock.getInetAddress().getHostAddress());
					if(!shuttingDown)
						threadPool.execute(new SMTPReqProcessor(sock,this));
					else
					{
						serverDownMessage(sock);
						sock.close();
					}
					sock=null;
				}
			}
		}
		catch(final Exception e)
		{
			// if we've been interrupted, servsock will be null and serverOK will be true
			if(servsock != null)
				Log.errOut(getName(),e.getMessage());
			else
				Log.infoOut(getName(),e.getMessage());
			// this prevents initServer() from running if run() has failed (eg socket in use)
			if (!serverOK)
				isOK = false;
		}

		try
		{
			if(servsock!=null)
				servsock.close();
			if(sock!=null)
				sock.close();
		}
		catch(final IOException e)
		{
		}
	}

	/**
	 * Close the listener socket and shut down the thread pool,
	 * turning away any requests in transit first.
	 */
	public void shutdown()
	{
		Log.sysOut(getName(),"Shutting down.");
		shuttingDown=true;
		try
		{
			if(servsock!=null)
			{
				servsock.close();
				servsock=null;
			}
			Thread.sleep(100);
		}
		catch(final Exception e)
		{
		}
		threadPool.shutdown();
		int att=0;
		while ((att < 100) && (threadPool.getActiveCount() > 0))
		{
			try
			{
				att++;
				Thread.sleep(100);
			}
			catch (final Exception e)
			{
			}
		}
		threadPool.shutdownNow();
	}

	@Override
	public void interrupt()
	{
		if(servsock!=null)
		{
			try
			{
				servsock.close();
				servsock = null;
			}
			catch(final IOException e)
			{
			}
		}
		super.interrupt();
	}

	/**
	 * Configuration and logging initialization according to the
	 * given ini file, for applications embedding the server.
	 *
	 * @param iniFile the path/name of the mail.ini
	 * @return the fully-loaded configuration
	 * @throws IOException a file error, typically file-not-found
	 */
	public static MailServerConfig initConfig(final String iniFile) throws IOException
	{
		final MailServerConfig config=new MailServerConfig();
		config.initConfig(iniFile);
		final String logFile=(config.getLogFilename().length()>0)?config.getLogFilename():"smtpserver";
		final Log log=Log.instance();
		log.configureLog(Log.Type.error, "BOTH");
		log.configureLog(Log.Type.warning, "BOTH");
		log.configureLog(Log.Type.info, "BOTH");
		if(config.isDebugging())
			log.configureLog(Log.Type.debug, "BOTH");
		else
			log.configureLog(Log.Type.debug, "OFF");
		log.configureLogFile(logFile, 1);
		return config;
	}

	/**
	 * Run the SMTP server from the command line using the given
	 * ini file (or the default "mail.ini" if no argument is
	 * supplied), and the default file-based mail store.
	 *
	 * @param args the ini file to read configuration from
	 */
	public static void main(final String[] args)
	{
		final String iniFile=(args.length>0)?args[0]:"mail.ini";
		try
		{
			// MUST be the first thing ever, or all logging fails:
			// the coffee_common Log must exist for this thread group!
			Log.instance();
			Log.sysOut("MailServer",ServerVersionString);
			final MailServerConfig config=initConfig(iniFile);
			final MailStore store=new com.planet_ink.coffee_smtp.backend.FileMailStore(config.getMailboxesPath(),config.getDomain());
			Log.sysOut("MailServer","Starting "+ServerVersionString+" server on port "+config.getPort()
				+" for domain "+config.getDomain());
			final MailServer server=new MailServer("SMTP",config,store);
			Runtime.getRuntime().addShutdownHook(new Thread("SMTP-Shutdown")
			{
				@Override
				public void run()
				{
					server.shutdown();
				}
			});
			server.start();
			try
			{
				server.join();
			}
			catch(final InterruptedException i)
			{
			}
			Log.sysOut("MailServer","Server stopped.");
		}
		catch(final Throwable t)
		{
			System.err.print("FAILED to start the SMTP server: "+t.getMessage()+" - ");
			t.printStackTrace(System.err);
			try { Log.errOut("MailServer","FAILED to start the SMTP server: "+t.getMessage()); } catch(Throwable t2) {}
			System.exit(-1);
		}
	}
}
