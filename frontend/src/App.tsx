import { BrowserRouter, Route, Routes } from 'react-router-dom';
import { Layout } from './components/Layout';
import { useEventStream } from './hooks/useEventStream';
import { AnalyticsPage } from './pages/AnalyticsPage';
import { DashboardPage } from './pages/DashboardPage';
import { FaultLabPage } from './pages/FaultLabPage';
import { JobDetailsPage } from './pages/JobDetailsPage';
import { JobExplorerPage } from './pages/JobExplorerPage';
import { WorkersPage } from './pages/WorkersPage';

export function App() {
  const { overview, streamState } = useEventStream();

  return (
    <BrowserRouter>
      <Routes>
        <Route element={<Layout streamState={streamState} />}>
          <Route path="/" element={<DashboardPage liveOverview={overview} />} />
          <Route path="/jobs" element={<JobExplorerPage />} />
          <Route path="/jobs/:jobId" element={<JobDetailsPage />} />
          <Route path="/workers" element={<WorkersPage />} />
          <Route path="/analytics" element={<AnalyticsPage />} />
          <Route path="/lab" element={<FaultLabPage />} />
        </Route>
      </Routes>
    </BrowserRouter>
  );
}
export default App;
