import React from 'react';
import {LayoutContent} from '@jahia/moonstone';
import './layout.css';

// Moonstone 2.21 types the content slot as the HTML attribute content too, a string.
type LayoutContentProps = Omit<React.ComponentProps<typeof LayoutContent>, 'content'> & {content: React.ReactNode};
const TypedLayoutContent = LayoutContent as React.ComponentType<LayoutContentProps>;

/**
 * The layout of the Results page of the accordion, as of jContent's own screens: a header, then the content on a gray
 * background. A wide table stays inside the route (layout.css), whose class a caller cannot replace.
 */
export const Layout = (props: Omit<LayoutContentProps, 'className'>) => <TypedLayoutContent {...props} className="fmdbLayout"/>;
