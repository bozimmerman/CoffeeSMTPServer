package com.planet_ink.coffee_smtp.util;

import java.text.*;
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
 * Some small general purpose static utilities that the SMTP server
 * needs.  Mostly formatting and safely-parsing.
 *
 * @author Bo Zimmerman
 */
public class SMTPUtil
{
	/**
	 * format used for the "Date:" mail header and the 220 blessed hello
	 */
	private final static SimpleDateFormat smtpDateFmt=new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z");

	/**
	 * Returns the given time in the standard RFC822-ish smtp
	 * date format, e.g. "Fri, 13 Oct 2026 10:26:22 -0400"
	 *
	 * @param time the milliseconds after Jan 1 1970
	 * @return the formatted date
	 */
	public final synchronized static String smtpDateFormat(final long time)
	{
		return smtpDateFmt.format(new Date(time));
	}

	/**
	 * Returns the given time in the standard RFC822-ish smtp
	 * date format, e.g. "Fri, 13 Oct 2026 10:26:22 -0400", for right now.
	 *
	 * @return the formatted date and time of now
	 */
	public final static String smtpDateNow()
	{
		return smtpDateFormat(System.currentTimeMillis());
	}

	/**
	 * Parses the given string as an integer, returning the given
	 * default value instead of throwing an exception if the
	 * string is not an integer.
	 *
	 * @param str the possibly non-integer string
	 * @param defaultNum the value to return on any error
	 * @return the int value, or defaultNum
	 */
	public static int parseInt(final String str, final int defaultNum)
	{
		if(str==null)
			return defaultNum;
		try
		{
			return Integer.parseInt(str.trim());
		}
		catch(final Exception e)
		{
		}
		return defaultNum;
	}

	/**
	 * Returns whether every character in the given string is
	 * ASCII, as RFC 5321 requires of envelope addresses unless
	 * the RFC 6531 SMTPUTF8 extension is in force.
	 *
	 * @param str the string to test, which may be null
	 * @return true if the string is null or entirely ASCII
	 */
	public static boolean isASCII(final String str)
	{
		if(str==null)
			return true;
		for(int i=0;i<str.length();i++)
			if(str.charAt(i)>127)
				return false;
		return true;
	}

	/**
	 * Returns whether the given string represents a valid
	 * (possibly huge) number, with no extraneous spaces.
	 *
	 * @param str the string to test
	 * @return true if it is a number, false otherwise
	 */
	public static boolean isNumber(final String str)
	{
		if(str==null)
			return false;
		if(str.trim().length()==0)
			return false;
		for(int i=0;i<str.trim().length();i++)
		{
			final char c=str.trim().charAt(i);
			if(!Character.isDigit(c))
				return false;
		}
		return true;
	}

	/**
	 * Splits the given comma-delimited string into its parts,
	 * trimming all of them, and returning a List of them.  If
	 * the string is null, an empty list is returned.  Empty
	 * entries are skipped if delimited only by commas.
	 *
	 * @param s the string to split
	 * @return a List of the split-up, trimmed parts
	 */
	public static List<String> parseCommas(final String s)
	{
		final List<String> list=new ArrayList<String>();
		if((s==null)||(s.length()==0))
			return list;
		int last=0;
		int x=0;
		for(x=0;x<s.length();x++)
		{
			if(s.charAt(x)==',')
			{
				String val=s.substring(last,x).trim();
				if(val.length()>0)
					list.add(val);
				last=x+1;
			}
		}
		if(last<s.length())
		{
			final String val=s.substring(last).trim();
			if(val.length()>0)
				list.add(val);
		}
		return list;
	}
}
