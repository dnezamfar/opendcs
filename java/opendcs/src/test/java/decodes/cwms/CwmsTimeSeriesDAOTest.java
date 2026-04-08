package decodes.cwms;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;

import decodes.sql.DbKey;
import decodes.tsdb.CTimeSeries;
import decodes.tsdb.VarFlags;
import fixtures.NonPoolingConnectionOwner;
import ilex.var.TimedVariable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class CwmsTimeSeriesDAOTest
{
	@Test
	public void testExceedsMaxTimeGap()
	{
		try(CwmsTimeSeriesDAO cwmsTimeSeriesDAO = new CwmsTimeSeriesDAO(new NonPoolingConnectionOwner(), "SWT"))
		{
			Calendar first = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
			first.set(2015, Calendar.JANUARY, 1, 0, 0, 0);
			Calendar second = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
			second.set(2015, Calendar.JANUARY, 9, 0, 0, 0);
			assertTrue(cwmsTimeSeriesDAO.exceedsMaxTimeGap(first.getTime(), second.getTime()));
			second.set(2015, Calendar.JANUARY, 8, 0, 0, 0);
			assertTrue(cwmsTimeSeriesDAO.exceedsMaxTimeGap(first.getTime(), second.getTime()));
		}
	}

	@Test
	public void testWithinMaxTimeGap()
	{
		try(CwmsTimeSeriesDAO cwmsTimeSeriesDAO = new CwmsTimeSeriesDAO(new NonPoolingConnectionOwner(), "SWT"))
		{
			Calendar first = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
			first.set(2015, Calendar.JANUARY, 1, 0, 0, 0);
			Calendar second = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
			second.set(2015, Calendar.JANUARY, 7, 23, 59, 59);
			assertFalse(cwmsTimeSeriesDAO.exceedsMaxTimeGap(first.getTime(), second.getTime()));
		}
	}

	@Test
	public void testFillTsArraysNoDuplicates() throws Exception
	{
		try (CwmsTimeSeriesDAO dao = new CwmsTimeSeriesDAO(new NonPoolingConnectionOwner(), "SWT"))
		{
			CTimeSeries ts = new CTimeSeries(DbKey.createDbKey(1), "~1Day", "R_");
			long baseTime = 1_700_000_000_000L; // arbitrary base timestamp

			// Add values in different minutes
			addWritableSample(ts, baseTime, 10.0);
			addWritableSample(ts, baseTime + 60_000L, 20.0);
			addWritableSample(ts, baseTime + 120_000L, 30.0);

			ArrayList<Long> msec = new ArrayList<>();
			ArrayList<Double> vals = new ArrayList<>();
			ArrayList<Integer> quals = new ArrayList<>();

			invokeFillTsArrays(dao, ts, msec, vals, quals, false);

			assertEquals(3, msec.size());
			assertEquals(10.0, vals.get(0));
			assertEquals(20.0, vals.get(1));
			assertEquals(30.0, vals.get(2));
		}
	}

	@Test
	public void testFillTsArraysDeduplicatesSameMinute() throws Exception
	{
		try (CwmsTimeSeriesDAO dao = new CwmsTimeSeriesDAO(new NonPoolingConnectionOwner(), "SWT"))
		{
			CTimeSeries ts = new CTimeSeries(DbKey.createDbKey(1), "~1Day", "R_");
			long baseTime = 1_700_000_000_000L;
			long minuteStart = (baseTime / 60_000L) * 60_000L;

			// Add two values in the same minute (different seconds)
			addWritableSample(ts, minuteStart + 1_000L, 10.0);
			addWritableSample(ts, minuteStart + 45_000L, 20.0);

			ArrayList<Long> msec = new ArrayList<>();
			ArrayList<Double> vals = new ArrayList<>();
			ArrayList<Integer> quals = new ArrayList<>();

			invokeFillTsArrays(dao, ts, msec, vals, quals, false);

			// Should keep only the last value (last-value-wins)
			assertEquals(1, msec.size());
			assertEquals(minuteStart + 45_000L, msec.get(0));
			assertEquals(20.0, vals.get(0));
		}
	}

	@Test
	public void testFillTsArraysMultipleGroupsOfDuplicates() throws Exception
	{
		try (CwmsTimeSeriesDAO dao = new CwmsTimeSeriesDAO(new NonPoolingConnectionOwner(), "SWT"))
		{
			CTimeSeries ts = new CTimeSeries(DbKey.createDbKey(1), "~1Day", "R_");
			long baseTime = 1_700_000_000_000L;
			long minute0 = (baseTime / 60_000L) * 60_000L;
			long minute1 = minute0 + 60_000L;

			// Minute 0: three values
			addWritableSample(ts, minute0 + 1_000L, 1.0);
			addWritableSample(ts, minute0 + 20_000L, 2.0);
			addWritableSample(ts, minute0 + 50_000L, 3.0);
			// Minute 1: two values
			addWritableSample(ts, minute1 + 5_000L, 10.0);
			addWritableSample(ts, minute1 + 30_000L, 11.0);

			ArrayList<Long> msec = new ArrayList<>();
			ArrayList<Double> vals = new ArrayList<>();
			ArrayList<Integer> quals = new ArrayList<>();

			invokeFillTsArrays(dao, ts, msec, vals, quals, false);

			// Should have 2 values, one per minute, each the last in its group
			assertEquals(2, msec.size());
			assertEquals(minute0 + 50_000L, msec.get(0));
			assertEquals(3.0, vals.get(0));
			assertEquals(minute1 + 30_000L, msec.get(1));
			assertEquals(11.0, vals.get(1));
		}
	}

	@Test
	public void testFillTsArraysNoOverwriteDeduplicates() throws Exception
	{
		try (CwmsTimeSeriesDAO dao = new CwmsTimeSeriesDAO(new NonPoolingConnectionOwner(), "SWT"))
		{
			CTimeSeries ts = new CTimeSeries(DbKey.createDbKey(1), "~1Day", "R_");
			long baseTime = 1_700_000_000_000L;
			long minuteStart = (baseTime / 60_000L) * 60_000L;

			// Add two no-overwrite values in the same minute
			TimedVariable tv1 = new TimedVariable(new Date(minuteStart + 5_000L), 100.0, 0);
			VarFlags.setNoOverwrite(tv1);
			ts.addSample(tv1);

			TimedVariable tv2 = new TimedVariable(new Date(minuteStart + 40_000L), 200.0, 0);
			VarFlags.setNoOverwrite(tv2);
			ts.addSample(tv2);

			ArrayList<Long> msec = new ArrayList<>();
			ArrayList<Double> vals = new ArrayList<>();
			ArrayList<Integer> quals = new ArrayList<>();

			invokeFillTsArrays(dao, ts, msec, vals, quals, true);

			assertEquals(1, msec.size());
			assertEquals(200.0, vals.get(0));
		}
	}

	private static void addWritableSample(CTimeSeries ts, long timeMs, double value)
	{
		TimedVariable tv = new TimedVariable(new Date(timeMs), value, 0);
		VarFlags.setToWrite(tv);
		ts.addSample(tv);
	}

	private static void invokeFillTsArrays(CwmsTimeSeriesDAO dao, CTimeSeries ts,
			ArrayList<Long> msec, ArrayList<Double> vals, ArrayList<Integer> quals,
			boolean noOverwrite) throws Exception
	{
		Method m = CwmsTimeSeriesDAO.class.getDeclaredMethod("fillTsArrays",
				CTimeSeries.class, ArrayList.class, ArrayList.class, ArrayList.class, boolean.class);
		m.setAccessible(true);
		m.invoke(dao, ts, msec, vals, quals, noOverwrite);
	}
}
